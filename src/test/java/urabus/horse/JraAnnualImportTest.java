package urabus.horse;

import java.io.IOException;
import java.time.*;
import java.util.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JraAnnualImportTest {
    private static final String FIRST="pw01sde1006202601010120260105/AA";
    private static final String SECOND="pw01sde1006202601010220260105/BB";
    private static final String MEETING="pw01srl10062026010120260105/CC";
    private static final LocalDate TODAY=LocalDate.of(2026,1,6);
    static class MemoryStore extends JraWebStore {
        final UUID generation=UUID.randomUUID();
        final Set<String> saved=new HashSet<>();
        int mask;
        MemoryStore(){super(null,null,null);}
        @Override AnnualProgress annualProgress(int year,int targetMask){return new AnnualProgress(generation,mask);}
        @Override boolean annualChecked(UUID generation,String token){return saved.contains(token);}
        @Override void annualCheckedSave(UUID generation,String token){saved.add(token);}
        @Override void annualMonthDone(int year,UUID generation,int month){mask|=1<<(month-1);}
        @Override public AnnualProgress periodProgress(int year,int fromMonth,int toMonth,int targetMask){assertEquals(1,fromMonth);assertEquals(1,toMonth);return new AnnualProgress(generation,mask);}
        @Override boolean periodChecked(UUID generation,String token){return saved.contains(token);}
        @Override void periodCheckedSave(UUID generation,String token){saved.add(token);}
        @Override void periodMonthDone(UUID generation,int month){mask|=1<<(month-1);}
        @Override public int save(JraWebParser.Bundle result,JraWebParser.Bundle odds,String token){
            assertEquals(LocalDate.of(2026,1,5),result.header().date());
            return 1;
        }
    }
    static class FixtureClient extends JraWebClient{
        int budget=4;
        final List<String> fetched=new ArrayList<>();
        @Override Session session(){
            return new Session(){
                int used;
                @Override boolean canFetch(int count){return used+count<=budget;}
                @Override Document get(Link link)throws IOException{
                    if(++used>budget)throw new IOException("test limit");
                    fetched.add(link.code());
                    if(link.equals(ARCHIVE))return Jsoup.parse("""
                        <title>過去レース結果検索 JRA</title>
                        <select id="kaisaiY_list"><option selected value="2026">2026</option></select>
                        <select id="kaisaiM_list"><option selected value="01">1</option></select>
                        <a onclick="doAction('/JRADB/accessS.html','%s')">1回中山1日</a>
                        """.formatted(MEETING));
                    if(link.code().equals(MEETING))return Jsoup.parse("""
                        <div id="race_list">
                        <a href="/JRADB/accessS.html?CNAME=%s">1R</a>
                        <a href="/JRADB/accessS.html?CNAME=%s">2R</a>
                        </div>
                        """.formatted(FIRST,SECOND));
                    if(!Set.of(FIRST,SECOND).contains(link.code()))throw new IOException("unexpected token");
                    String header=JraWebParserTest.HEADER.replace("2026年12月27日","2026年1月5日")
                        .replace("11レース",link.code().equals(FIRST)?"1レース":"2レース");
                    return Jsoup.parse("<div id='race_result'>"+header+
                        "<table><thead><tr><th class='place'>着順</th></tr></thead><tbody><tr><td class='place'>1</td>"+
                        JraWebParserTest.ROW+"<td class='time'>2:33.0</td><td class='odds_tan'>4.0</td></tr></tbody></table></div>");
                }
            };
        }
    }
    @Test void boundedBatchResumesWithoutRefetchingSavedRace()throws Exception{
        var client=new FixtureClient();
        var store=new MemoryStore();
        var service=new JraWebService(client,store);
        var first=service.annualResults(2026,TODAY,(n,m,t,s)->{});
        assertTrue(first.paused());
        assertEquals(1,first.saved());
        assertEquals(0,first.months());
        assertTrue(store.saved.contains(FIRST));
        client.fetched.clear();
        var second=service.annualResults(2026,TODAY,(n,m,t,s)->{});
        assertFalse(second.paused());
        assertEquals(1,second.saved());
        assertEquals(1,second.months());
        assertEquals(0,second.errors());
        assertFalse(client.fetched.contains(FIRST));
        assertTrue(store.saved.contains(SECOND));
    }
    @Test void selectedPeriodResumesWithoutRefetchingSavedRace()throws Exception{
        var client=new FixtureClient();
        var store=new MemoryStore();
        var service=new JraWebService(client,store);
        var first=service.annualResults(2026,1,1,TODAY,(n,m,t,s)->{});
        assertTrue(first.paused());assertEquals(1,first.saved());
        client.fetched.clear();
        var second=service.annualResults(2026,1,1,TODAY,(n,m,t,s)->{});
        assertFalse(second.paused());assertEquals(1,second.saved());assertEquals(1,second.months());
        assertFalse(client.fetched.contains(FIRST));assertTrue(store.saved.contains(SECOND));
    }
    @Test void selectedJuneThroughNovemberDoesNotStartInJanuaryAndContinuesAfterAMonthError()throws Exception{
        var requestedMonths=new ArrayList<Integer>();
        var savedMonths=new ArrayList<Integer>();
        var mask=new int[]{0};
        var generation=UUID.randomUUID();
        var checked=new HashSet<String>();
        var store=new JraWebStore(null,null,null){
            @Override AnnualProgress annualProgress(int year,int targetMask){throw new AssertionError("Full-year checkpoint must not be used");}
            @Override public AnnualProgress periodProgress(int year,int fromMonth,int toMonth,int targetMask){
                assertEquals(2026,year);assertEquals(6,fromMonth);assertEquals(11,toMonth);
                assertEquals(0b11111100000,targetMask);
                return new AnnualProgress(generation,mask[0]);
            }
            @Override void periodMonthDone(UUID g,int month){assertEquals(generation,g);mask[0]|=1<<(month-1);}
            @Override boolean periodChecked(UUID g,String token){return checked.contains(token);}
            @Override void periodCheckedSave(UUID g,String token){checked.add(token);}
            @Override public int save(JraWebParser.Bundle result,JraWebParser.Bundle odds,String token){
                savedMonths.add(result.header().date().getMonthValue());return 1;
            }
        };
        var client=new JraWebClient(){
            @Override Session session(){return new Session(){
                @Override boolean canFetch(int n){return true;}
                @Override Document get(Link link)throws IOException{
                    if(link.equals(ARCHIVE))return Jsoup.parse("""
                        <title>過去レース結果検索 JRA</title>
                        <select id="kaisaiY_list"><option selected value="2026">2026</option></select>
                        <select id="kaisaiM_list"><option selected value="12">12</option></select>
                        <script>var yearMonth="202612"; var a='pw01skl00';var b='pw01skl10';
                        objParam["2606"]="AA";objParam["2607"]="BB";objParam["2608"]="CC";objParam["2609"]="DD";objParam["2610"]="EE";objParam["2611"]="FF";</script>
                        """);
                    String code=link.code();
                    if(code.contains("skl")){
                        int month=Integer.parseInt(code.substring(code.indexOf("2026")+4,code.indexOf("2026")+6));
                        requestedMonths.add(month);
                        if(month==7)return Jsoup.parse("<title>error page</title>");
                        String mm=String.format(Locale.ROOT,"%02d",month);
                        return Jsoup.parse("""
                            <title>過去レース結果検索 JRA</title>
                            <select id="kaisaiY_list"><option selected value="2026">2026</option></select>
                            <select id="kaisaiM_list"><option selected value="%s">%s</option></select>
                            <a onclick="doAction('/JRADB/accessS.html','pw01srl1006202601012026%s05/AA')">1回中山1日</a>
                            """.formatted(mm,mm,mm));
                    }
                    int month=JraWebClient.date(link).orElseThrow().getMonthValue();
                    String mm=String.format(Locale.ROOT,"%02d",month);
                    if(code.contains("srl"))return Jsoup.parse("<div id='race_list'><a href='/JRADB/accessS.html?CNAME=pw01sde100620260101012026"+mm+"05/AA'>1R</a></div>");
                    String header=JraWebParserTest.HEADER.replace("2026年12月27日","2026年"+month+"月5日").replace("11レース","1レース");
                    return Jsoup.parse("<div id='race_result'>"+header+"<table><thead><tr><th class='place'>着順</th></tr></thead><tbody><tr><td class='place'>1</td>"+
                        JraWebParserTest.ROW+"<td class='time'>2:33.0</td><td class='odds_tan'>4.0</td></tr></tbody></table></div>");
                }
            };}
        };
        var result=new JraWebService(client,store).annualResults(2026,6,11,LocalDate.of(2026,12,31),(n,m,t,s)->{});
        assertEquals(List.of(6,7,8,9,10,11),requestedMonths);
        assertEquals(List.of(6,8,9,10,11),savedMonths);
        assertEquals(5,result.saved());assertEquals(5,result.months());assertEquals(6,result.targetMonths());
        assertEquals(1,result.errors());assertFalse(result.paused());
    }
    @Test void futureYearDoesNotRequestHistoricalResults()throws Exception{
        var client=new FixtureClient();
        var result=new JraWebService(client,new MemoryStore()).annualResults(2027,TODAY,(n,m,t,s)->{});
        assertEquals(0,result.targetMonths());
        assertTrue(client.fetched.isEmpty());
    }
}
