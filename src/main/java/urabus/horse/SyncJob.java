package urabus.horse;
import java.sql.*;
import java.time.*;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class SyncJob {
    public static final ZoneId JST=ZoneId.of("Asia/Tokyo");
    static final long LOCK_KEY=821684923L;
    private static final Logger log=LoggerFactory.getLogger(SyncJob.class);
    private final DataSource ds; private final JdbcTemplate db; private final SyncSettings cfg;
    private final FeedSettingsService settings; private final JraCalendarService jra; private final JraWebService web;
    private final FeedClient client; private final FeedWriter writer; private final HorseListRepository horseList; private final JockeyListRepository jockeyList;
    SyncJob(DataSource ds,JdbcTemplate db,SyncSettings cfg,FeedClient client,FeedWriter writer,HorseListRepository horseList,JockeyListRepository jockeyList,FeedSettingsService settings,JraCalendarService jra,JraWebService web){
        this.ds=ds;this.db=db;this.cfg=cfg;this.client=client;this.writer=writer;this.horseList=horseList;this.jockeyList=jockeyList;this.settings=settings;this.jra=jra;this.web=web;
    }
    @Scheduled(cron="${racing.sync.cron}",zone="Asia/Tokyo")
    public void scheduled(){ if(cfg.enabled()) run(); }
    @EventListener(ApplicationReadyEvent.class)
    public void start(){ if(cfg.enabled()&&cfg.runOnStart())run(); }
    interface Work { int run() throws Exception; }
    private boolean task(String name,Work work){
        Long id=db.queryForObject("INSERT INTO racing_app.sync_runs(provider,task,status) VALUES (?,?,'RUNNING') RETURNING id",
            Long.class,cfg.provider(),name);
        try{
            int n=work.run();
            db.update("UPDATE racing_app.sync_runs SET status=?,records=?,finished_at=now(),message=? WHERE id=?",
                n==0?"NO_DATA":"SUCCESS",n,n==0?"対象期間に登録対象データなし":null,id);
            return true;
        }catch(Exception e){
            log.warn("Sync task {} failed: {}",name,e.getClass().getSimpleName());
            db.update("UPDATE racing_app.sync_runs SET status='FAILED',finished_at=now(),message=? WHERE id=?",
                e.getClass().getSimpleName()+"（取得元・設定・データ整合性を確認。個別レースは保存済みの場合あり）",id);
            return false;
        }
    }
    enum RunResult { COMPLETED, PARTIAL, BUSY, FAILED }
    public RunResult run(){
        try(Connection c=ds.getConnection(); Statement s=c.createStatement()){
            try(ResultSet rs=s.executeQuery("SELECT pg_try_advisory_lock("+LOCK_KEY+")")){
                rs.next();if(!rs.getBoolean(1)){log.info("Sync already running");return RunResult.BUSY;}
            }
            try{
                db.update("UPDATE racing_app.sync_runs SET status='FAILED',finished_at=now(),message='前回処理が中断されました' WHERE status='RUNNING'");
                boolean ok=true;
                LocalDate today=LocalDate.now(JST), tomorrow=today.plusDays(1), from=today.minusDays(Math.max(1,cfg.lookbackDays()));
                LocalDate next=today.plusDays(30);
                if("jra".equals(settings.current().mode())){
                    ok &= task("JRA_CALENDAR",()->jra.importYear(today.getYear()));
                    if(today.getMonthValue()==12)ok &= task("JRA_NEXT_YEAR",()->jra.importYear(today.getYear()+1));
                    ok &= task("JRA_JOCKEYS",web::jockeys);
                    ok &= task("JRA_RESULTS",()->web.results(today.minusDays(Math.min(14,Math.max(1,cfg.lookbackDays()))),today));
                    ok &= task("JRA_ENTRIES",()->web.upcoming(today,today.plusDays(7),false));
                    ok &= task("JRA_ODDS",()->web.upcoming(tomorrow,tomorrow,true));
                }else{
                ok &= task("HORSES",()->writer.horses(client.fetch("horses",from,today,Feed.Horse[].class)));
                ok &= task("SCHEDULE",()->writer.races(client.fetch("races",from,next,Feed.Race[].class),from,next));
                ok &= task("RESULTS",()->writer.results(client.fetch("results",from,today,Feed.Result[].class),from,today));
                ok &= task("TOMORROW_ODDS",()->writer.odds(client.fetch("odds",tomorrow,tomorrow,Feed.Odds[].class),tomorrow));
                }
                ok &= task("HORSE_STATS",()->{horseList.refresh();return 1;});
                ok &= task("JOCKEY_STATS",()->{jockeyList.refresh();return 1;});
                ok &= task("RACE_HISTORY",()->{db.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY racing_app.race_start_history_v6");return 1;});
            return ok?RunResult.COMPLETED:RunResult.PARTIAL;
            }finally{ s.execute("SELECT pg_advisory_unlock("+LOCK_KEY+")"); }
        }catch(SQLException e){log.error("Sync lock/database error: {}",e.getSQLState());return RunResult.FAILED;}
    }
}
