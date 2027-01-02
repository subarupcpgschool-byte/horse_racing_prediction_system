package urabus.horse;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class HorseIdentityMatcherTest {
    private static HorseIdentityMatcher.Profile p(String key,Integer birth,String sex,String first,String last,String jra,String nar){
        return new HorseIdentityMatcher.Profile(key,"テストホース",birth,sex,false,
            first==null?null:LocalDate.parse(first),last==null?null:LocalDate.parse(last),jra,nar);
    }
    @Test void combinesHistoricalJraAndNarWithinGeneration(){
        var m=HorseIdentityMatcher.match(List.of(
            p("H:10",2020,"牡","2022-01-01","2023-01-01",null,null),
            p("F:jra",2020,"牡","2023-02-01","2024-01-01","JRA:1",null),
            p("F:nar",2020,"セン","2024-02-01","2025-01-01",null,"nar1")));
        assertEquals("H:10",m.get("F:jra"));assertEquals("H:10",m.get("F:nar"));
    }
    @Test void sevenYearBoundaryAndNoTransitiveChain(){
        var m=HorseIdentityMatcher.match(List.of(p("H:1",2010,"牡",null,null,null,null),
            p("H:2",2016,"牡",null,null,null,null),p("H:3",2022,"牡",null,null,null,null),
            p("H:4",2017,"牡",null,null,null,null)));
        assertEquals(m.get("H:1"),m.get("H:2"));
        assertNotEquals(m.get("H:1"),m.get("H:4"));assertNotEquals(m.get("H:1"),m.get("H:3"));
    }
    @Test void observedSevenYearGapSeparatesUnknownBirth(){
        var m=HorseIdentityMatcher.match(List.of(p("H:1",null,"牝","2012-01-01","2014-06-01",null,null),
            p("H:2",null,"牝","2021-06-01","2023-01-01",null,null)));
        assertNotEquals(m.get("H:1"),m.get("H:2"));
    }
    @Test void sameNameDifferentSexOrOfficialIdsAreNotMerged(){
        var m=HorseIdentityMatcher.match(List.of(p("H:1",2020,"牡",null,null,"JRA:1",null),
            p("H:2",2020,"牝",null,null,null,null),p("H:3",2020,"牡",null,null,"JRA:2",null)));
        assertEquals(3,new HashSet<>(m.values()).size());
    }
    @Test void missingDateAndAmbiguousAliasAreNotForced(){
        var m=HorseIdentityMatcher.match(List.of(p("H:1",2020,"牡",null,null,"JRA:1",null),
            p("H:2",2020,"牡",null,null,"JRA:2",null),p("F:maybe",2020,"牡",null,null,null,null),
            p("F:unknown",null,null,null,null,null,null)));
        assertEquals(4,new HashSet<>(m.values()).size());
    }
    @Test void normalizesSexLabels(){
        assertEquals("牡",HorseIdentityMatcher.sex("C"));assertEquals("牝",HorseIdentityMatcher.sex("F"));
        assertEquals("セン",HorseIdentityMatcher.sex("G"));assertNull(HorseIdentityMatcher.sex("不明"));
    }
}
