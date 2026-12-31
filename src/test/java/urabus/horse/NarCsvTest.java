package urabus.horse;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.time.YearMonth;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.*;
class NarCsvTest {
    private static InputStream zip(Map<String,String> files)throws IOException{
        var out=new ByteArrayOutputStream();
        try(var z=new ZipOutputStream(out)){for(var e:files.entrySet()){z.putNextEntry(new ZipEntry(e.getKey()));z.write(e.getValue().getBytes(StandardCharsets.UTF_8));z.closeEntry();}}
        return new ByteArrayInputStream(out.toByteArray());
    }
    @Test void parsesOfficialRaceSchemaWithQuotesAndStatuses()throws Exception{
        var input=zip(Map.of(
            "199801_racelist.csv","\ufeff競馬場,競走年月日,レース番号,発走時刻,レース名,芝ダート区分,距離,馬場,頭数\r\n大井,19980101,1,1200,\"レース,名称\",ダート,1600,良,2\r\n",
            "199801_horselist.csv","競馬場,競走年月日,レース番号,馬番,馬名,生年月日,着順,着差,タイム,騎手名,馬体重\n大井,19980101,1,1,馬A,19940301,1,,1351,騎手A,480\n大井,19980101,1,2,馬B,19940302,,失格,,騎手B,470\n",
            "199801_payback.csv","競馬場,競走年月日,レース番号,単勝払戻金（円）\n大井,19980101,1,300\n大井,19980101,1,400\n"));
        var d=NarCsv.races(input,YearMonth.of(1998,1));
        assertEquals(1,d.races().size());assertEquals("レース,名称",d.races().getFirst().name());
        assertEquals("FINAL",d.races().getFirst().status());assertTrue(d.races().getFirst().fieldComplete());assertEquals(2,d.horses().size());
        assertEquals("1:35.1",d.horses().getFirst().time());assertEquals("失格",d.horses().get(1).finish());
        assertTrue(d.paybacks().values().iterator().next().contains("400"));
    }
    @Test void selectsOnlyWinOddsAndHandlesSplitFiles()throws Exception{
        String hdr="競馬場,競走年月日,レース番号,賭式,番号1,オッズ\n";
        var input=zip(Map.of("202603_01_odds.csv",hdr+"大井,20260301,1,単勝,2,3.8\n大井,20260301,1,３連単,2,88.8\n",
            "202603_02_odds.csv",hdr+"大井,20260311,1,単勝,3,2.1\n"));
        assertEquals(2,NarCsv.odds(input,YearMonth.of(2026,3)).size());
    }
    @Test void rejectsWrongZipAndHeader()throws Exception{
        assertThrows(IOException.class,()->NarCsv.races(zip(Map.of("bad.csv","a,b\n")),YearMonth.of(1998,1)));
    }
    @Test void linkUsesOfficialQuery(){assertEquals("https://www.keiba.go.jp/KeibaWeb/DataDownload/RaceDataDownload?type=monthly&k_year=1998&k_month=1",NarImportService.url(YearMonth.of(1998,1),false).toString());}
}
