package urabus.horse;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

class JraWebParserTest {
    static final String HEADER="""
        <div class="race_header"><div class="date_line"><div class="date">2026年12月27日（日曜） 5回中山8日</div>
        <div class="time">発走時刻：15時40分</div><div class="baba"><ul><li class="turf"><span class="txt">稍重</span></li></ul></div></div>
        <div class="race_title"><div class="race_number"><img alt="11レース"></div><h2><span class="race_name">テスト競走</span></h2>
        <div class="type"><div class="course">コース：2,500メートル（芝・右）</div></div></div></div>
        """;
    static final String ROW="""
        <td class="waku"><img alt="枠1白"></td><td class="num">1</td>
        <td class="horse"><a href="/JRADB/accessU.html?CNAME=pw01dud102022123456/AA">テスト馬</a></td>
        <td class="age">牡4</td><td class="weight">58.0</td><td class="jockey">テスト 騎手</td>
        <td class="trainer">テスト 調教師</td><td class="h_weight">516<span>(+6)</span></td>
        """;
    @Test void parsesRaceAndStableHorseId(){
        var b=JraWebParser.parse(Jsoup.parse("<div id='race_result'>"+HEADER+"<table><thead><tr><th class='place'>着順</th></tr></thead><tbody><tr><td class='place'>1</td>"+ROW+"<td class='time'>2:33.0</td></tr></tbody></table></div>"),"RESULT",Instant.now());
        assertEquals("JRA:2026-12-27:中山:11",b.header().key());
        assertEquals(2500,b.header().distance());
        assertEquals("JRA:2022123456",b.horses().getFirst().horseKey());
        assertEquals("1",b.results().getFirst().finishRaw());
        assertEquals(516,b.results().getFirst().bodyWeight().intValueExact());
    }
    @Test void parsesOddsWithoutGuessingUnknownValues(){
        var b=JraWebParser.parse(Jsoup.parse(HEADER+"<div id='odds_list'><table class='tanpuku'><tbody><tr>"+ROW+"<td class='odds_tan'>4.0</td></tr></tbody></table></div>"),"ODDS",Instant.now());
        assertEquals(4,b.odds().getFirst().winOdds().intValueExact());
    }
    @Test void followsPublishedLinksOnly(){
        var root=Jsoup.parse("<a onclick=\"return doAction('/JRADB/accessS.html', 'pw01srl10062026050820261227/BD');\">5回中山8日</a>");
        var links=JraWebClient.meetings(root,"s",LocalDate.of(2026,12,27),LocalDate.of(2026,12,27));
        assertEquals(1,links.size());assertTrue(links.getFirst().post());
        assertTrue(JraWebClient.link(Jsoup.parse("<a href='https://example.com/JRADB/accessS.html?CNAME=pw01sli00/AF'>x</a>").selectFirst("a")).isEmpty());
    }
    @Test void archiveMonthUsesPublishedCodesAndChecksSelectedMonth(){
        var page=Jsoup.parse("""
          <title>過去レース結果検索　JRA</title>
          <select id="kaisaiY_list"><option selected value="2026">2026</option></select>
          <select id="kaisaiM_list"><option selected value="12">12</option></select>
          <script>
          var objParam = new Array();objParam["2601"]="CB";objParam["2612"]="5F";objParam["9801"]="41";
          var yearMonth = "202612";
          if(Number(arg) >= yearMonth){param = 'pw01skl00' + String(arg) + '/';}
          else {param = 'pw01skl10' + String(arg) + '/';}
          </script>
          <a onclick="return doAction('/JRADB/accessS.html', 'pw01srl10062026050120261205/72');">5回中山1日</a>
          """);
        assertEquals("pw01skl10202601/CB",JraWebClient.archiveMonth(page,YearMonth.of(2026,1)).code());
        assertEquals("pw01skl00202612/5F",JraWebClient.archiveMonth(page,YearMonth.of(2026,12)).code());
        assertTrue(JraWebClient.archiveMatches(page,YearMonth.of(2026,12)));
        assertFalse(JraWebClient.archiveMatches(page,YearMonth.of(2026,1)));
        assertThrows(IllegalArgumentException.class,()->JraWebClient.archiveMonth(page,YearMonth.of(2025,1)));
        assertEquals(1,JraWebClient.meetings(page,"s",LocalDate.of(2026,12,1),LocalDate.of(2026,12,31)).size());
        assertEquals(LocalDate.of(1998,1,4),JraWebClient.date(new JraWebClient.Link("/JRADB/accessS.html","pw01srl10061998010119980104/AA",true)).orElseThrow());
    }
    @Test void parsesRoster(){
        var list=JraWebParser.jockeyProfiles(Jsoup.parse("<a>テスト 騎手（生年月日：2006年7月20日）</a>"),false);
        assertEquals(LocalDate.of(2006,7,20),list.getFirst().birth());
        assertThrows(IllegalArgumentException.class,()->JraWebParser.parse(Jsoup.parse(HEADER),"RESULT",Instant.now()));
    }
}
