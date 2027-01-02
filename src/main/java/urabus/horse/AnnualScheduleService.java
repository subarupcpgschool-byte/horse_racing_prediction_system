package urabus.horse;

import jakarta.annotation.PreDestroy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Manual, month-by-month annual race schedule import. Shares the daily sync database lock. */
@Service
public class AnnualScheduleService {
    public static final String TASK="ANNUAL_SCHEDULE";
    public static final int FIRST_YEAR=1988;
    private static final Logger log=LoggerFactory.getLogger(AnnualScheduleService.class);
    private final DataSource ds;
    private final JdbcTemplate db;
    private final SyncSettings cfg;
    private final FeedClient client;
    private final FeedSettingsService settings;
    private final FeedWriter writer;
    private final JraCalendarService jra; private final JraWebService web; private final HorseListRepository horseList; private final JockeyListRepository jockeyList;
    private final AtomicBoolean running=new AtomicBoolean();
    private final ExecutorService executor=Executors.newSingleThreadExecutor();

    AnnualScheduleService(DataSource ds,JdbcTemplate db,SyncSettings cfg,FeedClient client,FeedWriter writer,FeedSettingsService settings,JraCalendarService jra,JraWebService web,HorseListRepository horseList,JockeyListRepository jockeyList){
        this.ds=ds;this.db=db;this.cfg=cfg;this.client=client;this.writer=writer;this.settings=settings;this.jra=jra;this.web=web;this.horseList=horseList;this.jockeyList=jockeyList;
    }

    public enum Start { STARTED, BUSY, NOT_CONFIGURED, INVALID_YEAR, INVALID_PERIOD, FAILED }
    public boolean isRunning(){return running.get();}
    public boolean feedConfigured(){
        return settings.current().configured();
    }
    static boolean validYear(int year,int currentYear){return year>=FIRST_YEAR && year<=currentYear+1;}
    static boolean validRange(int fromYear,int throughYear,int currentYear){return fromYear>=FIRST_YEAR&&fromYear<=throughYear&&throughYear<=currentYear;}
    static boolean validPeriod(int fromMonth,int toMonth){return fromMonth>=1&&toMonth<=12&&fromMonth<=toMonth;}
    static Feed.Race[] racesForMonth(Feed.Race[] races,YearMonth period){
        return Arrays.stream(races).filter(r->{
            LocalDate date=Objects.requireNonNull(Objects.requireNonNull(r,"レース情報がnull").raceDate(),"開催日が未登録");
            return YearMonth.from(date).equals(period);
        }).toArray(Feed.Race[]::new);
    }

    public Start startRecent(){
        if(!"jra".equals(settings.current().mode()))return Start.NOT_CONFIGURED;
        return startInternal(LocalDate.now(SyncJob.JST).getYear(),1,12,true,null);
    }
    public Start start(int year){return start(year,1,12);}
    public Start start(int year,int fromMonth,int toMonth){return startInternal(year,fromMonth,toMonth,false,null);}
    public Start startRange(int fromYear,int throughYear){
        if(!validRange(fromYear,throughYear,LocalDate.now(SyncJob.JST).getYear()))return Start.INVALID_YEAR;
        if(!"jra".equals(settings.current().mode()))return Start.NOT_CONFIGURED;
        return startInternal(fromYear,1,12,false,throughYear);
    }
    private Start startInternal(int year,int fromMonth,int toMonth,boolean recent,Integer rangeEnd){
        if(!validYear(year,LocalDate.now(SyncJob.JST).getYear()))return Start.INVALID_YEAR;
        if(!validPeriod(fromMonth,toMonth))return Start.INVALID_PERIOD;
        if(!feedConfigured())return Start.NOT_CONFIGURED;
        if(!running.compareAndSet(false,true))return Start.BUSY;

        Connection lockConnection=null;
        boolean locked=false, handedOff=false;
        Long id=null;
        try{
            lockConnection=ds.getConnection();
            try(Statement s=lockConnection.createStatement();
                ResultSet rs=s.executeQuery("SELECT pg_try_advisory_lock("+SyncJob.LOCK_KEY+")")){
                rs.next();locked=rs.getBoolean(1);
            }
            if(!locked)return Start.BUSY;
            if(!feedConfigured()||((recent||rangeEnd!=null)&&!"jra".equals(settings.current().mode())))return Start.NOT_CONFIGURED;
            db.update("UPDATE racing_app.sync_runs SET status='FAILED',finished_at=now(),message='前回の年間取得が中断されました' WHERE provider=? AND task=? AND status='RUNNING'",cfg.provider(),TASK);
            id=db.queryForObject("INSERT INTO racing_app.sync_runs(provider,task,status,message) VALUES (?,?,'RUNNING',?) RETURNING id",
                Long.class,cfg.provider(),TASK,recent?"JRA直近詳細を取得中":rangeEnd!=null?year+"〜"+rangeEnd+"年：取得準備中":year+"年"+fromMonth+"〜"+toMonth+"月：取得準備中");
            if(id==null)throw new IllegalStateException("実行履歴の作成失敗");
            final long runId=id;
            final Connection connection=lockConnection;
            executor.execute(()->runLocked(year,fromMonth,toMonth,runId,connection,recent,rangeEnd));
            handedOff=true;
            return Start.STARTED;
        }catch(Exception e){
            log.warn("Annual schedule could not start: {}",e.getClass().getSimpleName());
            if(id!=null)finishSafely(id,"FAILED",0,year+"年：開始できませんでした");
            return Start.FAILED;
        }finally{
            // The worker owns this connection after submission. Otherwise release it here.
            if(!handedOff){
                release(lockConnection,locked);
                running.set(false);
            }
        }
    }

    private void runLocked(int year,int fromMonth,int toMonth,long id,Connection connection,boolean recent,Integer rangeEnd){
        int total=0, succeeded=0;
        final String periodLabel=rangeEnd==null?year+"年"+fromMonth+"〜"+toMonth+"月":year+"〜"+rangeEnd+"年";
        final int monthCount=toMonth-fromMonth+1;
        final boolean wholeYear=fromMonth==1&&toMonth==12;
        var failures=new ArrayList<Integer>();
        try{
            if(rangeEnd!=null){
                var report=web.rangeResults(year,rangeEnd,LocalDate.now(SyncJob.JST),(saved,months,target,message)->db.update(
                    "UPDATE racing_app.sync_runs SET records=?,message=? WHERE id=?",saved,
                    periodLabel+"： "+months+"/"+target+"か月確認済み、今回の詳細 "+saved+"件： "+message,id));
                total=report.saved();
                int errors=report.errors();
                if(total>0){
                    db.update("UPDATE racing_app.sync_runs SET records=?,message=? WHERE id=?",total,
                        periodLabel+"：レース取得終了。馬・騎手・レースの集計更新中（"+total+"件）",id);
                    try{horseList.refresh();}
                    catch(Exception e){errors++;log.warn("Range JRA statistics failed: {}",e.getMessage());}
                }
                String status=report.paused()?"PAUSED":errors>0||report.months()<report.targetMonths()
                    ?(total==0&&report.months()==0?"FAILED":"PARTIAL"):"SUCCESS";
                finishSafely(id,status,total,periodLabel+"： "+report.months()+"/"+report.targetMonths()+"か月確認済み、今回の詳細 "
                    +total+"件、失敗 "+errors+"件。"+report.note());
                return;
            }
            if(recent){
                var today=LocalDate.now(SyncJob.JST);
                int errors=0;
                try{total+=web.jockeys();}catch(Exception e){errors++;log.warn("JRA jockey roster failed: {}",e.getMessage());}
                try{total+=web.results(today.minusDays(Math.min(14,Math.max(1,cfg.lookbackDays()))),today);}
                catch(Exception e){errors++;log.warn("JRA results failed: {}",e.getMessage());}
                try{total+=web.upcoming(today,today.plusDays(7),false);}
                catch(Exception e){errors++;log.warn("JRA entries failed: {}",e.getMessage());}
                try{total+=web.upcoming(today.plusDays(1),today.plusDays(1),true);}
                catch(Exception e){errors++;log.warn("JRA odds failed: {}",e.getMessage());}
                try{horseList.refresh();}
                catch(Exception e){errors++;log.warn("JRA statistics failed: {}",e.getMessage());}
                finishSafely(id,errors==0?(total==0?"NO_DATA":"SUCCESS"):(total==0?"FAILED":"PARTIAL"),total,
                    "JRA直近詳細：成功処理の件数 "+total+"、失敗処理 "+errors+"（部分保存済みの可能性あり）");
                return;
            }
            if("jra".equals(settings.current().mode())){
                int calendarCount=0; boolean calendarFailed=false;
                try{if(wholeYear)calendarCount=jra.importYear(year);}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw e;}
                catch(Exception e){calendarFailed=true;log.warn("JRA calendar import {} failed: {}",year,e.getMessage());}
                final int officialCount=calendarCount;
                final String calendarMessage=!wholeYear?"指定期間のレース詳細":calendarFailed?"公式カレンダー未取得（既存保持）":"公式カレンダー "+calendarCount+"件";
                var today=LocalDate.now(SyncJob.JST);
                var report=web.annualResults(year,fromMonth,toMonth,today,(saved,months,target,message)->db.update(
                    "UPDATE racing_app.sync_runs SET records=?,message=? WHERE id=?",officialCount+saved,
                    periodLabel+"："+calendarMessage+"、過去レース "+months+"/"+target+"か月確認済み、詳細 "+saved+"件： "+message,id));
                total=calendarCount+report.saved();
                int errors=report.errors()+(calendarFailed?1:0);
                int upcomingCount=0;
                // The archive has no future entries; the official entry index covers published upcoming races.
                if(!report.paused()&&report.months()==report.targetMonths()){
                    LocalDate start=today.isAfter(LocalDate.of(year,fromMonth,1))?today:LocalDate.of(year,fromMonth,1);
                    LocalDate end=today.plusDays(7).isBefore(YearMonth.of(year,toMonth).atEndOfMonth())?today.plusDays(7):YearMonth.of(year,toMonth).atEndOfMonth();
                    if(!start.isAfter(end)){
                        try{upcomingCount+=web.upcoming(start,end,false);}
                        catch(InterruptedException e){Thread.currentThread().interrupt();throw e;}
                        catch(Exception e){errors++;log.warn("Annual JRA upcoming failed: {}",e.getMessage());}
                        var tomorrow=today.plusDays(1);
                        if(tomorrow.getYear()==year&&tomorrow.getMonthValue()>=fromMonth&&tomorrow.getMonthValue()<=toMonth){
                            try{upcomingCount+=web.upcoming(tomorrow,tomorrow,true);}
                            catch(InterruptedException e){Thread.currentThread().interrupt();throw e;}
                            catch(Exception e){errors++;log.warn("Annual JRA upcoming odds failed: {}",e.getMessage());}
                        }
                    }
                }
                total+=upcomingCount;
                if(report.saved()>0||upcomingCount>0){
                    try{horseList.refresh();}
                    catch(Exception e){errors++;log.warn("Annual JRA statistics failed: {}",e.getMessage());}
                }
                String message=periodLabel+"："+calendarMessage+"、過去レース "+report.months()+"/"+report.targetMonths()+"か月確認済み、今回の詳細 "+report.saved()+"件、公開済み出馬・オッズ処理 "+upcomingCount+"件、失敗 "+errors+"件。"+report.note();
                String status=report.paused()?"PAUSED":errors>0?(total==0&&report.months()==0?"FAILED":"PARTIAL"):total==0&&report.months()==0?"NO_DATA":"SUCCESS";
                finishSafely(id,status,total,message);
                return;
            }
            for(int month=fromMonth;month<=toMonth;month++){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                var period=YearMonth.of(year,month);
                try{
                    var from=period.atDay(1); var through=period.atEndOfMonth();
                    // Some file feeds contain a full year. Filter explicitly before writing.
                    Feed.Race[] races=racesForMonth(client.fetch("races",from,through,Feed.Race[].class),period);
                    // Race entry foreign keys require the horse master. Schedule-only feeds need no horses.
                    if(Arrays.stream(races).anyMatch(r->r.entries()!=null && !r.entries().isEmpty()))
                        writer.horses(client.fetch("horses",from,through,Feed.Horse[].class));
                    total+=writer.races(races,from,through);
                    succeeded++;
                }catch(InterruptedException e){Thread.currentThread().interrupt();throw e;}
                catch(Exception e){
                    failures.add(month);
                    log.warn("Annual schedule {}-{} failed: {}",year,month,e.getClass().getSimpleName());
                }
                db.update("UPDATE racing_app.sync_runs SET records=?,message=? WHERE id=?",
                    total,periodLabel+"："+(month-fromMonth+1)+"/"+monthCount+"か月処理済み（失敗 "+failures.size()+"か月）",id);
            }
            String status=failures.isEmpty()?(total==0?"NO_DATA":"SUCCESS"):(succeeded==0?"FAILED":"PARTIAL");
            String message=periodLabel+"："+monthCount+"/"+monthCount+"か月処理済み、登録・更新 "+total+"件";
            if(!failures.isEmpty())message+="、失敗月 "+failures;
            if(status.equals("NO_DATA"))message+="（取得元の対象データなし）";
            finishSafely(id,status,total,message);
        }catch(Exception e){
            log.warn("Annual schedule interrupted: {}",e.getClass().getSimpleName());
            finishSafely(id,"FAILED",total,periodLabel+"：処理中断（完了済み "+total+"件）");
        }finally{
            release(connection,true);
            running.set(false);
        }
    }

    private void finishSafely(long id,String status,int records,String message){
        try{db.update("UPDATE racing_app.sync_runs SET status=?,records=?,message=?,finished_at=now() WHERE id=?",
            status,records,message,id);}
        catch(Exception e){log.warn("Annual schedule history update failed: {}",e.getClass().getSimpleName());}
    }

    private void release(Connection connection,boolean locked){
        if(connection==null)return;
        if(locked){
            try(Statement s=connection.createStatement()){
                s.execute("SELECT pg_advisory_unlock("+SyncJob.LOCK_KEY+")");
            }catch(SQLException e){
                log.warn("Annual schedule unlock failed: {}",e.getSQLState());
                // Do not return a potentially locked physical session to the pool.
                try{connection.abort(Runnable::run);}catch(Exception ignored){}
            }
        }
        try{connection.close();}catch(SQLException e){log.warn("Annual schedule connection close failed: {}",e.getSQLState());}
    }

    @PreDestroy
    void stop(){executor.shutdownNow();}
}
