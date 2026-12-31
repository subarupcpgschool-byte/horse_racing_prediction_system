package urabus.horse;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.*;
import org.springframework.stereotype.Service;

/** Executes the same daily tasks without changing the configured cron or enable flags. */
@Service
public class ManualSyncService {
    private final SyncJob sync;
    private final NarImportService nar;
    private final FeedSettingsService settings;
    private final AnnualScheduleService annual;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"manual-daily-sync");t.setDaemon(true);return t;
    });
    public record Status(boolean running,String message){}
    private volatile Status status=new Status(false,"未実行");
    ManualSyncService(SyncJob sync,NarImportService nar,FeedSettingsService settings,AnnualScheduleService annual){
        this.sync=sync;this.nar=nar;this.settings=settings;this.annual=annual;
    }
    Status status(){return status;}
    boolean narEnabled(){return nar.enabled();}
    synchronized boolean start(boolean includeNar){
        if(status.running()||annual.isRunning()||nar.running())return false;
        status=new Status(true,"一括更新を開始しています");
        try{worker.submit(()->execute(includeNar));}
        catch(RejectedExecutionException e){status=new Status(false,"更新を開始できませんでした");return false;}
        return true;
    }
    private void execute(boolean includeNar){
        String central;
        try{
            status=new Status(true,"中央競馬・集計の更新中");
            central=settings.current().configured()?switch(sync.run()){
                case COMPLETED -> "中央競馬：完了（各処理の結果は更新ログを参照）";
                case PARTIAL -> "中央競馬：一部失敗（更新ログを確認してください）";
                case BUSY -> "中央競馬：他の同期処理が実行中のため未実行";
                case FAILED -> "中央競馬：DB処理に失敗";
            }:"中央競馬：取得元が未設定のため未実行";
        }catch(Exception e){central="中央競馬：更新失敗（実行ログを確認してください）";}
        try{
            if(includeNar){
                status=new Status(true,central+" / 地方競馬を更新中");
                central+=" / "+nar.runRecent();
            }
        }catch(Exception e){central+=" / 地方競馬：更新失敗（実行ログを確認してください）";}
        finally{status=new Status(false,central);}
    }
    @PreDestroy void close(){worker.shutdownNow();}
}
