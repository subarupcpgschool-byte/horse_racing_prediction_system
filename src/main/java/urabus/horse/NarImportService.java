package urabus.horse;

import jakarta.annotation.PreDestroy;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.sql.*;
import java.time.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Single-worker resumable official monthly downloads; no bulk run until user starts it. */
@Service
public class NarImportService {
    static final YearMonth FIRST=YearMonth.of(1998,1),FIRST_ODDS=YearMonth.of(2026,3);
    static final ZoneId JST=ZoneId.of("Asia/Tokyo");
    private static final Logger log=LoggerFactory.getLogger(NarImportService.class);
    private final NarStore store;private final DataSource ds;private final JdbcTemplate db;
    private final HorseListRepository horses;private final JockeyListRepository jockeys;
    private final boolean enabled;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"nar-import");t.setDaemon(true);return t;});
    private final AtomicBoolean running=new AtomicBoolean(),stop=new AtomicBoolean();
    private volatile String message="未実行";
    NarImportService(NarStore store,DataSource ds,JdbcTemplate db,HorseListRepository horses,JockeyListRepository jockeys,
                     @Value("${racing.nar.enabled:false}") boolean enabled){
        this.store=store;this.ds=ds;this.db=db;this.horses=horses;this.jockeys=jockeys;this.enabled=enabled;
    }
    boolean running(){return running.get();} boolean enabled(){return enabled;} String message(){return message;}
    void stop(){stop.set(true);message="現在の月の処理後に停止します";}
    @PreDestroy void close(){stop.set(true);worker.shutdownNow();}
    static URI url(YearMonth month,boolean odds){
        return URI.create("https://www.keiba.go.jp/KeibaWeb/DataDownload/"+(odds?"OddsDataDownload":"RaceDataDownload")+"?type=monthly&k_year="+month.getYear()+"&k_month="+month.getMonthValue());
    }
    InputStream download(YearMonth month,boolean odds)throws Exception{
        HttpRequest req=HttpRequest.newBuilder(url(month,odds)).timeout(Duration.ofMinutes(4))
            .header("Accept","application/zip,application/octet-stream,*/*").header("User-Agent","RacingForecast-NAR/1.0").GET().build();
        var response=http.send(req,HttpResponse.BodyHandlers.ofInputStream());
        if(response.statusCode()!=200){response.body().close();throw new IOException("NAR HTTP "+response.statusCode());}
        var in=new BufferedInputStream(response.body());
        try{
            in.mark(4);byte[] sig=in.readNBytes(4);in.reset();
            if(sig.length!=4||sig[0]!='P'||sig[1]!='K')throw new IOException("ZIP以外の応答（提供元または対象月を確認）");
            return in;
        }catch(Exception e){
            try{in.close();}catch(IOException closeError){e.addSuppressed(closeError);}
            throw e;
        }
    }
    boolean start(YearMonth from,YearMonth to,boolean odds,boolean force){
        if(from.isBefore(FIRST)||to.isAfter(YearMonth.now(JST))||from.isAfter(to))throw new IllegalArgumentException("対象範囲は1998年1月から当月までです");
        if(!running.compareAndSet(false,true))return false;
        stop.set(false);message="開始準備中";
        worker.submit(()->run(from,to,odds,force));return true;
    }
    @Scheduled(cron="${racing.nar.cron:0 0 3 * * *}",zone="Asia/Tokyo")
    public void daily(){if(enabled){YearMonth current=YearMonth.now(JST);start(current.minusMonths(1),current,true,true);}}
    // Manual dashboard orchestration invokes the same recent-month logic synchronously.
    String runRecent(){
        if(!running.compareAndSet(false,true))return "地方競馬：既に実行中です。";
        stop.set(false);message="開始準備中";
        YearMonth current=YearMonth.now(JST);
        run(current.minusMonths(1),current,true,true);
        return "地方競馬："+message;
    }
    private boolean lock(Statement s)throws SQLException{
        try(ResultSet rs=s.executeQuery("SELECT pg_try_advisory_lock("+SyncJob.LOCK_KEY+")")){return rs.next()&&rs.getBoolean(1);}
    }
    private void refresh(){
        horses.refresh();jockeys.refresh();db.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY racing_app.race_start_history_v6");
    }
    private static final class Progress {
        int races, odds, failed, skipped, failureLogErrors;
        String summary(){
            return "レース成功 "+races+"か月 / オッズ成功 "+odds+"か月 / 失敗 "+failed+"件 / 完了済みスキップ "+skipped+"件"
                +(failureLogErrors==0?"":" / 失敗履歴の保存不可 "+failureLogErrors+"件（サーバーログを確認）");
        }
    }
    // Keep failure handling at the monthly file boundary; a save is already transactional.
    private void importMonth(YearMonth month, boolean odds,boolean force,Progress progress)throws InterruptedException{
        String kind=odds?"ODDS":"RACE";
        String label=odds?"確定単勝オッズ":"レース情報";
        boolean recent=month.equals(YearMonth.now(JST));
        try{
            if(!force&&!recent&&store.complete(month,kind)){progress.skipped++;return;}
            message=month+" "+label+"を取得中（"+progress.summary()+"）";
            store.mark(month,kind,"RUNNING",0,null);
            if(odds){
                java.util.List<NarCsv.Odds> data;
                try(InputStream in=download(month,true)){data=NarCsv.odds(in,month);}
                store.saveOdds(data,month);
                progress.odds++;
            }else{
                NarCsv.Data data;
                try(InputStream in=download(month,false)){data=NarCsv.races(in,month);}
                store.save(data,month);
                progress.races++;
            }
        }catch(InterruptedException e){
            recordFailure(month,kind,e,progress);
            throw e; // cancellation/shutdown is not an ordinary failed monthly file
        }catch(Exception e){
            recordFailure(month,kind,e,progress);
            message=month+" "+label+"をスキップ（"+progress.summary()+"）";
        }
        // Retain the original rate limit, including failed attempts.
        if(!stop.get())pauseBetweenDownloads();
    }
    void pauseBetweenDownloads()throws InterruptedException{Thread.sleep(2000);}
    private void recordFailure(YearMonth month,String kind,Exception e,Progress progress){
        progress.failed++;
        log.warn("NAR monthly import failed ({} {}): {}",month,kind,error(e));
        try{store.mark(month,kind,"FAILED",0,error(e));}
        catch(Exception logError){
            progress.failureLogErrors++;
            log.warn("NAR monthly failure history could not be saved ({} {}): {}",month,kind,error(logError));
        }
    }
    void run(YearMonth from,YearMonth to,boolean odds,boolean force){
        Progress progress=new Progress();
        try(Connection c=ds.getConnection();Statement s=c.createStatement()){
            if(!lock(s)){message="他の同期処理が実行中です。再実行してください";return;}
            try{
                for(YearMonth month=from;!month.isAfter(to)&&!stop.get();month=month.plusMonths(1)){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    importMonth(month,false,force,progress);
                }
                if(odds)for(YearMonth month=from.isBefore(FIRST_ODDS)?FIRST_ODDS:from;!month.isAfter(to)&&!stop.get();month=month.plusMonths(1)){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    importMonth(month,true,force,progress);
                }
                message=(stop.get()?"停止しました":progress.failed>0?"取得終了（一部失敗・再実行で再取得可能）":"取得完了")
                    +"："+progress.summary();
            }finally{
                try{
                    if(progress.races>0){
                        String previous=message;message="期待値・一覧を再集計中（"+progress.summary()+"）";
                        try{refresh();message=previous;}catch(Exception e){message="データ保存済み。集計更新失敗（再集計ボタンを使用）："+error(e)+" / "+progress.summary();}
                    }
                }finally{s.execute("SELECT pg_advisory_unlock("+SyncJob.LOCK_KEY+")");}
            }
        }catch(InterruptedException e){
            message="停止しました（再実行で再開可能）："+progress.summary();
            Thread.currentThread().interrupt();
        }catch(Exception e){message="中断："+error(e)+" / "+progress.summary()+"。保存済みの月は再開時にスキップします";}
        finally{running.set(false);}
    }
    boolean rebuild(){
        if(!running.compareAndSet(false,true))return false;
        worker.submit(()->{try(Connection c=ds.getConnection();Statement s=c.createStatement()){
            if(!lock(s)){message="他の同期処理が実行中です";return;}
            try{message="再集計中";refresh();message="再集計完了";}finally{s.execute("SELECT pg_advisory_unlock("+SyncJob.LOCK_KEY+")");}
        }catch(Exception e){message="再集計失敗："+error(e);}finally{running.set(false);}});
        return true;
    }
    private static String error(Exception e){String s=e.getMessage();return e.getClass().getSimpleName()+": "+(s==null?"":s.substring(0,Math.min(s.length(),180)));}
}
