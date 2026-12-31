package urabus.horse;

import org.junit.jupiter.api.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ManualSyncServiceTest {
    @Test void runsCentralThenNarAndRejectsDoubleSubmission() throws Exception {
        var sync=mock(SyncJob.class);
        var nar=mock(NarImportService.class);
        var settings=mock(FeedSettingsService.class);
        var annual=mock(AnnualScheduleService.class);
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        when(settings.current()).thenReturn(new FeedSettingsService.Source("jra","","",false));
        when(sync.run()).thenAnswer(invocation->{
            entered.countDown();
            assertTrue(release.await(5,TimeUnit.SECONDS));
            return SyncJob.RunResult.COMPLETED;
        });
        when(nar.runRecent()).thenReturn("地方競馬：取得完了");
        var service=new ManualSyncService(sync,nar,settings,annual);
        try{
            assertTrue(service.start(true));
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            assertFalse(service.start(true));
            verify(nar,never()).runRecent();
            release.countDown();
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(service.status().running()&&System.nanoTime()<until)Thread.sleep(10);
            assertFalse(service.status().running());
            assertTrue(service.status().message().contains("取得完了"));
            var order=inOrder(sync,nar);
            order.verify(sync).run();order.verify(nar).runRecent();
        }finally{release.countDown();service.close();}
    }
    @Test void refusesWhileAnnualOrNarImportIsRunning(){
        var sync=mock(SyncJob.class);
        var nar=mock(NarImportService.class);
        var annual=mock(AnnualScheduleService.class);
        when(annual.isRunning()).thenReturn(true,false);
        when(nar.running()).thenReturn(true);
        var service=new ManualSyncService(sync,nar,mock(FeedSettingsService.class),annual);
        try{
            assertFalse(service.start(true));assertFalse(service.start(false));
            verify(sync,never()).run();
        }finally{service.close();}
    }
}
