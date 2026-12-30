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
    private static final Logger log=LoggerFactory.getLogger(SyncJob.class);
    private final DataSource ds; private final JdbcTemplate db; private final SyncSettings cfg;
    private final FeedClient client; private final FeedWriter writer; private final HorseListRepository horseList;
    SyncJob(DataSource ds,JdbcTemplate db,SyncSettings cfg,FeedClient client,FeedWriter writer,HorseListRepository horseList){
        this.ds=ds;this.db=db;this.cfg=cfg;this.client=client;this.writer=writer;this.horseList=horseList;
    }
    @Scheduled(cron="${racing.sync.cron}",zone="Asia/Tokyo")
    public void scheduled(){ if(cfg.enabled()) run(); }
    @EventListener(ApplicationReadyEvent.class)
    public void start(){ if(cfg.enabled()&&cfg.runOnStart())run(); }
    interface Work { int run() throws Exception; }
    private void task(String name,Work work){
        Long id=db.queryForObject("INSERT INTO racing_app.sync_runs(provider,task,status) VALUES (?,?,'RUNNING') RETURNING id",
            Long.class,cfg.provider(),name);
        try{
            int n=work.run();
            db.update("UPDATE racing_app.sync_runs SET status=?,records=?,finished_at=now(),message=? WHERE id=?",
                n==0?"NO_DATA":"SUCCESS",n,n==0?"対象期間に登録対象データなし":null,id);
        }catch(Exception e){
            log.warn("Sync task {} failed: {}",name,e.getClass().getSimpleName());
            db.update("UPDATE racing_app.sync_runs SET status='FAILED',finished_at=now(),message=? WHERE id=?",
                e.getClass().getSimpleName()+"（取得元・設定・データ整合性を確認）",id);
        }
    }
    public void run(){
        try(Connection c=ds.getConnection(); Statement s=c.createStatement()){
            try(ResultSet rs=s.executeQuery("SELECT pg_try_advisory_lock(821684923)")){
                rs.next();if(!rs.getBoolean(1)){log.info("Sync already running");return;}
            }
            try{
                db.update("UPDATE racing_app.sync_runs SET status='FAILED',finished_at=now(),message='前回処理が中断されました' WHERE status='RUNNING'");
                LocalDate today=LocalDate.now(JST), tomorrow=today.plusDays(1), from=today.minusDays(Math.max(1,cfg.lookbackDays()));
                LocalDate next=today.plusDays(30);
                task("HORSES",()->writer.horses(client.fetch("horses",from,today,Feed.Horse[].class)));
                task("SCHEDULE",()->writer.races(client.fetch("races",from,next,Feed.Race[].class),from,next));
                task("RESULTS",()->writer.results(client.fetch("results",from,today,Feed.Result[].class),from,today));
                task("TOMORROW_ODDS",()->writer.odds(client.fetch("odds",tomorrow,tomorrow,Feed.Odds[].class),tomorrow));
                task("HORSE_STATS",()->{horseList.refresh();return 1;});
            }finally{ s.execute("SELECT pg_advisory_unlock(821684923)"); }
        }catch(SQLException e){log.error("Sync lock/database error: {}",e.getSQLState());}
    }
}
