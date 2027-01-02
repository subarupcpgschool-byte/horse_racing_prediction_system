package urabus.horse;

import jakarta.annotation.PreDestroy;
import java.sql.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Service
class HorseIdentityRefreshService {
    private static final Logger log=LoggerFactory.getLogger(HorseIdentityRefreshService.class);
    private final DataSource ds;
    private final HorseListRepository horses;
    private final AtomicBoolean running=new AtomicBoolean();
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"horse-identity-refresh");t.setDaemon(true);return t;});
    @org.springframework.beans.factory.annotation.Value("${horse.identity.auto-initialize:false}")
    private boolean autoInitialize;
    private volatile String message="未実行";
    HorseIdentityRefreshService(DataSource ds,HorseListRepository horses){this.ds=ds;this.horses=horses;}
    boolean running(){return running.get();}
    String message(){return message;}
    @EventListener(ApplicationReadyEvent.class)
    public void initialize(){
        if(horses.identityInitialized()){message="統合済みの集計を利用しています";return;}
        message="統合未実行：従来の集計を表示中。DBの空き容量を確認後、統合・再集計を実行してください。";
        if(autoInitialize)start();
    }
    boolean start(){
        if(!running.compareAndSet(false,true))return false;
        message="統合準備中";
        try{worker.submit(this::run);}catch(RejectedExecutionException e){running.set(false);message="開始できません";return false;}
        return true;
    }
    private void run(){
        try(Connection c=ds.getConnection();Statement s=c.createStatement()){
            try(ResultSet r=s.executeQuery("SELECT pg_try_advisory_lock("+SyncJob.LOCK_KEY+")")){
                if(!r.next()||!r.getBoolean(1)){message="他の同期処理が実行中です。完了後に再実行してください";return;}
            }
            try{message="同名馬の照合・集計中";horses.refresh();message="同名馬の統合・再集計が完了しました";}
            finally{
                try{s.execute("SELECT pg_advisory_unlock("+SyncJob.LOCK_KEY+")");}
                catch(SQLException e){try{c.abort(Runnable::run);}catch(Exception ignored){}throw e;}
            }
        }catch(Exception e){log.warn("Horse identity refresh failed",e);message=HorseSnapshotState.diskFull(e)?"DBの空き領域不足（53100）：ディスク容量を確保して再実行してください。以前の集計は保持されています。":"統合・再集計失敗：サーバーログを確認してください";}
        finally{running.set(false);}
    }
    @PreDestroy void close(){worker.shutdownNow();}
}
