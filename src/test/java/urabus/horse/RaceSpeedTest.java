package urabus.horse;

import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RaceSpeedTest {
    @Test void parseOfficialAndHistoricalTimeFormats(){
        assertEquals(new BigDecimal("94.5"),RaceSpeed.seconds("1:34.5"));
        assertEquals(new BigDecimal("366.40"),RaceSpeed.seconds("6:6.40"));
        assertEquals(new BigDecimal("94.5"),RaceSpeed.seconds("９４．５"));
        for(String invalid:List.of("0:00.0","1:60.0","失格","1345","-1.0","—"))
            assertNull(RaceSpeed.seconds(invalid),invalid);
    }
    @Test void maximumOfValidCompletedRuns(){
        var h=List.<Map<String,Object>>of(
            Map.of("outcome","RANK","distance_m",1600,"race_time","1:36.0"),
            Map.of("outcome","RANK","distance_m",2000,"race_time","1:58.0"),
            Map.of("outcome","DQ","distance_m",1600,"race_time","0:10.0"),
            Map.of("outcome","NONFINISH","distance_m",1600,"race_time","0:05.0"),
            Map.of("outcome","RANK","distance_m",1600,"race_time","—"),
            Map.of("outcome","RANK","race_time","1:00.0"));
        assertEquals(new BigDecimal("61.02"),RaceSpeed.maximum(h));
        assertNull(RaceSpeed.maximum(h.subList(2,h.size())));
    }
    @Test void averageUsesOnlyValidCompletedRunsAndRoundsAfterAveraging(){
        var h=List.<Map<String,Object>>of(
            Map.of("outcome","RANK","distance_m",1600,"race_time","1:36.0"),
            Map.of("outcome","RANK","distance_m",2000,"race_time","1:58.0"),
            Map.of("outcome","DQ","distance_m",1600,"race_time","0:10.0"),
            Map.of("outcome","NONFINISH","distance_m",1600,"race_time","0:05.0"),
            Map.of("outcome","RANK","distance_m",1600,"race_time","—"),
            Map.of("outcome","RANK","race_time","1:00.0"));
        var summary=RaceSpeed.summarize(h);
        assertEquals(new BigDecimal("61.02"),summary.maximum());
        assertEquals(new BigDecimal("60.51"),summary.average());
        assertEquals(new RaceSpeed.Summary(null,null),RaceSpeed.summarize(h.subList(2,h.size())));
        assertEquals(new RaceSpeed.Summary(null,null),RaceSpeed.summarize(List.of()));
        assertEquals(new BigDecimal("60.00"),RaceSpeed.summarize(h.subList(0,1)).average());
    }
    @Test void speedsRankDescendingAndSkipUnavailableAndNonRunners(){
        List<Map<String,Object>> rows=new ArrayList<>();
        for(String v:List.of("60","65","65","62","70","—")){
            Map<String,Object> row=new HashMap<>();
            if(!"—".equals(v))row.put("maxSpeed",new BigDecimal(v));
            rows.add(row);
        }
        rows.get(4).put("status","SCRATCHED");
        RaceSpeed.assignRanks(rows);
        assertEquals(Arrays.asList(4,1,1,3,null,null),rows.stream().map(r->r.get("predictionRank")).toList());
    }
    @Test void oddsNumericalAndMissing(){
        assertEquals(new BigDecimal("10.2"),RaceSpeed.odds("10.2"));
        assertEquals(new BigDecimal("2.0"),RaceSpeed.odds("２．０"));
        assertNull(RaceSpeed.odds("未取得"));
        assertNull(RaceSpeed.odds("0.0"));
    }
}
