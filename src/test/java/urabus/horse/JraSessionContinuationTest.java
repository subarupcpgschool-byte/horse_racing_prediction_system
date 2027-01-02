package urabus.horse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JraSessionContinuationTest {
    private static final JraWebClient.Link LINK=JraWebClient.ARCHIVE;
    @Test void exact180BoundaryWaitsBefore181stAndPreservesCumulativeCount()throws Exception{
        var client=new JraWebClient();
        var sleeps=new ArrayList<Long>();
        var notes=new ArrayList<String>();
        var session=client.new Session(){
            @Override void sleep(long ms){if(ms==COOLDOWN_MS)sleeps.add(ms);}
            @Override Document fetch(JraWebClient.Link link){return Jsoup.parse("<title>fixture</title>");}
        };
        session.enableAutoContinuation();
        for(int i=0;i<180;i++)session.get(LINK,"2026-01-05 1R",notes::add);
        assertEquals(180,session.totalRequests());assertTrue(sleeps.isEmpty());
        assertTrue(session.canFetch(2));
        session.get(LINK,"2026-01-06 2R",notes::add);
        assertEquals(181,session.totalRequests());assertEquals(List.of(5000L),sleeps);
        assertTrue(notes.stream().anyMatch(n->n.contains("2026-01-06")&&n.contains("180/180")&&n.contains("待機中")));
        assertTrue(notes.stream().anyMatch(n->n.contains("0/180")&&n.contains("累計 180")&&n.contains("取得再開")));
        for(int i=181;i<361;i++)session.get(LINK);
        assertEquals(361,session.totalRequests());assertEquals(List.of(5000L,5000L),sleeps);
    }
    @Test void ordinarySessionRetainsHardCap()throws Exception{
        var client=new JraWebClient();
        var session=client.new Session(2){
            @Override void sleep(long ms){if(ms==COOLDOWN_MS)fail("bounded session must not auto-continue");}
            @Override Document fetch(JraWebClient.Link link){return Jsoup.parse("<title>fixture</title>");}
        };
        session.get(LINK);session.get(LINK);assertFalse(session.canFetch(1));
        assertThrows(IOException.class,()->session.get(LINK));assertEquals(2,session.totalRequests());
    }
    @Test void networkErrorIsNotRetried()throws Exception{
        var client=new JraWebClient();
        var attempts=new int[]{0};
        var session=client.new Session(){
            @Override void sleep(long ms){fail("no automatic retry");}
            @Override Document fetch(JraWebClient.Link link)throws IOException{attempts[0]++;throw new IOException("JRA HTTP 429");}
        };
        session.enableAutoContinuation();
        assertThrows(IOException.class,()->session.get(LINK));
        assertEquals(1,attempts[0]);assertEquals(1,session.totalRequests());
    }
    @Test void interruptDuringCooldownPreventsNextRequest()throws Exception{
        var client=new JraWebClient();
        var session=client.new Session(1){
            @Override void sleep(long ms)throws InterruptedException{if(ms==COOLDOWN_MS)throw new InterruptedException();}
            @Override Document fetch(JraWebClient.Link link){return Jsoup.parse("<title>fixture</title>");}
        };
        session.enableAutoContinuation();session.get(LINK);
        assertThrows(InterruptedException.class,()->session.get(LINK));assertEquals(1,session.totalRequests());
    }
}
