package urabus.horse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.YearMonth;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class NarImportServiceTest {
    private static final YearMonth MAR=YearMonth.of(2026,3), APR=MAR.plusMonths(1), MAY=MAR.plusMonths(2);
    private NarStore store;
    private HorseListRepository horses;
    private JockeyListRepository jockeys;
    private JdbcTemplate db;
    private NarImportService service;

    @BeforeEach void setup()throws Exception{
        store=mock(NarStore.class);horses=mock(HorseListRepository.class);jockeys=mock(JockeyListRepository.class);
        db=mock(JdbcTemplate.class);
        DataSource ds=mock(DataSource.class);
        Connection connection=mock(Connection.class);
        Statement statement=mock(Statement.class);
        ResultSet lock=mock(ResultSet.class);
        when(ds.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenReturn(lock);
        when(lock.next()).thenReturn(true);when(lock.getBoolean(1)).thenReturn(true);
        service=spy(new NarImportService(store,ds,db,horses,jockeys,false));
        doNothing().when(service).pauseBetweenDownloads();
        doAnswer(i -> fixture(i.getArgument(0),i.getArgument(1))).when(service).download(any(YearMonth.class),anyBoolean());
    }
    @AfterEach void close(){service.close();Thread.interrupted();}

    private static InputStream fixture(YearMonth month,boolean odds)throws IOException{
        String prefix=month.toString().replace("-","");
        String date=prefix+"01";
        Map<String,String> files=odds
            ?Map.of(prefix+"_odds.csv","競馬場,競走年月日,レース番号,賭式,番号1,オッズ\n大井,"+date+",1,単勝,1,2.5\n")
            :Map.of(prefix+"_racelist.csv","競馬場,競走年月日,レース番号,発走時刻,レース名,芝ダート区分,距離,馬場,頭数\n大井,"+date+",1,1200,テスト,ダート,1600,良,1\n",
                prefix+"_horselist.csv","競馬場,競走年月日,レース番号,馬番,馬名,生年月日,着順,着差,タイム,騎手名,馬体重\n大井,"+date+",1,1,馬A,20230301,1,,1351,騎手A,480\n",
                prefix+"_payback.csv","競馬場,競走年月日,レース番号,単勝払戻金（円）\n大井,"+date+",1,250\n");
        var out=new ByteArrayOutputStream();
        try(var z=new ZipOutputStream(out)){
            for(var e:files.entrySet()){z.putNextEntry(new ZipEntry(e.getKey()));z.write(e.getValue().getBytes(StandardCharsets.UTF_8));z.closeEntry();}
        }
        return new ByteArrayInputStream(out.toByteArray());
    }
    @Test void downloadFailureSkipsMonthAndContinuesToLaterMonth()throws Exception{
        doThrow(new IOException("HTTP 404")).when(service).download(APR,false);
        service.run(MAR,MAY,false,true);
        verify(store).save(any(),eq(MAR));verify(store,never()).save(any(),eq(APR));verify(store).save(any(),eq(MAY));
        verify(store).mark(eq(APR),eq("RACE"),eq("FAILED"),eq(0),contains("404"));
        verify(horses).refresh();verify(jockeys).refresh();
        assertTrue(service.message().contains("一部失敗"));
        assertTrue(service.message().contains("レース成功 2か月"));
        assertTrue(service.message().contains("失敗 1件"));
    }
    @Test void parseAndRegistrationFailuresDoNotBlockLaterFiles()throws Exception{
        doReturn(new ByteArrayInputStream(new byte[]{0,1,2})).when(service).download(MAR,false);
        when(store.save(any(),eq(APR))).thenThrow(new IllegalStateException("DB registration"));
        service.run(MAR,MAY,false,true);
        verify(store).mark(eq(MAR),eq("RACE"),eq("FAILED"),eq(0),anyString());
        verify(store).mark(eq(APR),eq("RACE"),eq("FAILED"),eq(0),contains("DB registration"));
        verify(store).save(any(),eq(MAY));
        assertTrue(service.message().contains("失敗 2件"));
    }
    @Test void racesAndOddsContinueIndependently()throws Exception{
        doThrow(new IOException("race unavailable")).when(service).download(MAR,false);
        doThrow(new IOException("odds unavailable")).when(service).download(APR,true);
        service.run(MAR,MAY,true,true);
        verify(store).save(any(),eq(MAY));verify(store).saveOdds(anyList(),eq(MAR));verify(store).saveOdds(anyList(),eq(MAY));
        verify(store).mark(eq(APR),eq("ODDS"),eq("FAILED"),eq(0),anyString());
        assertTrue(service.message().contains("オッズ成功 2か月"));
        assertTrue(service.message().contains("失敗 2件"));
    }
    @Test void completedMonthsAreSkippedButFailedMonthsCanBeRetried()throws Exception{
        when(store.complete(MAR,"RACE")).thenReturn(true);
        service.run(MAR,APR,false,false);
        verify(service,never()).download(MAR,false);verify(store).save(any(),eq(APR));
        assertTrue(service.message().contains("完了済みスキップ 1件"));
    }
    @Test void failureHistoryWriteErrorDoesNotStopOtherMonths()throws Exception{
        doThrow(new IOException("source unavailable")).when(service).download(MAR,false);
        doThrow(new IllegalStateException("history unavailable")).when(store).mark(eq(MAR),eq("RACE"),eq("FAILED"),eq(0),anyString());
        service.run(MAR,APR,false,true);
        verify(store).save(any(),eq(APR));
        assertTrue(service.message().contains("失敗履歴の保存不可 1件"));
    }
    @Test void explicitStopDoesNotStartFollowingMonths()throws Exception{
        doAnswer(i->{service.stop();return fixture(MAR,false);}).when(service).download(MAR,false);
        service.run(MAR,MAY,true,true);
        verify(store).save(any(),eq(MAR));verify(service,never()).download(APR,false);verify(service,never()).download(MAR,true);
        assertTrue(service.message().startsWith("停止しました"));
    }
    @Test void interruptedDownloadDoesNotContinue()throws Exception{
        doThrow(new InterruptedException()).when(service).download(MAR,false);
        service.run(MAR,MAY,false,true);
        assertTrue(Thread.interrupted());
        verify(service,never()).download(APR,false);
        assertTrue(service.message().startsWith("停止しました"));
    }
}
