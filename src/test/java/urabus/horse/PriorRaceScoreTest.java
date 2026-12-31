package urabus.horse;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PriorRaceScoreTest {
    @Test void rawScoreAndIndependentDistanceMultipliers() {
        var result=PriorRaceScore.calculate(List.of(
            Map.of("race_score",136,"finish_rank",1,"distance_m",1600,"distance_points",17),
            Map.of("race_score",80,"finish_rank",2,"distance_m",1800,"distance_points",16),
            Map.of("race_score",-20,"outcome","DQ","distance_m",2000),
            Map.of("finish_rank",4)
        ),2023,2026,new BigDecimal("120"),10,1700,List.of(
            Map.of("distance_m",2400,"distance_points",80),
            Map.of("distance_m",1600,"distance_points",50)
        ));
        assertEquals(new BigDecimal("65.33"),result.horseRaceAverage());
        assertEquals(25,result.agePoints());
        assertEquals(new BigDecimal("90.33"),result.horse());
        assertEquals(new BigDecimal("271.00"),result.horseWeighted());
        assertEquals(new BigDecimal("120.00"),result.jockey());
        assertEquals(new BigDecimal("12.00"),result.jockeyAverage());
        assertEquals(new BigDecimal("13.44"),result.jockeyWeighted());
        assertEquals(new BigDecimal("284.44"),result.total());
        assertEquals(1,result.horseMatch().rank());
        assertEquals(2,result.jockeyMatch().rank());
        assertEquals(4,result.runs());
        assertEquals(3,result.scoredRuns());
        assertEquals(1,result.disqualifications());
    }
    @Test void sameScoreKeepsAllDistancesAndDenseRank() {
        var r=DistancePreference.rank(List.of(
            Map.of("distance_m",1000,"distance_points",8),
            Map.of("distance_m",1000,"distance_points",2),
            Map.of("distance_m",2000,"distance_points",10),
            Map.of("distance_m",3000,"distance_points",9),
            Map.of("distance_m",4000,"distance_points",8),
            Map.of("distance_m",5000,"distance_points",7)
        ));
        assertEquals(List.of(1,1,2,3),r.stream().map(DistancePreference.Ranked::rank).toList());
        assertEquals(List.of(1000,2000,3000,4000),r.stream().map(DistancePreference.Ranked::meters).toList());
        assertEquals(new BigDecimal("3.0"),DistancePreference.match(r,1250,false).multiplier());
        assertEquals(new BigDecimal("1.0"),DistancePreference.match(r,1251,false).multiplier());
        assertEquals(new BigDecimal("1.5"),DistancePreference.match(r,2000,true).multiplier());
        assertEquals(new BigDecimal("2.0"),DistancePreference.match(r,3000,false).multiplier());
        assertEquals(new BigDecimal("1.4"),DistancePreference.match(r,3000,true).multiplier());
        assertEquals(new BigDecimal("1.5"),DistancePreference.match(r,4000,false).multiplier());
        assertEquals(new BigDecimal("1.2"),DistancePreference.match(r,4000,true).multiplier());
    }
    @Test void unknownDistanceAndNoResultsUseNeutralMultiplier() {
        assertEquals(new BigDecimal("1.0"),DistancePreference.match(List.of(),1800,false).multiplier());
        assertEquals(new BigDecimal("1.0"),DistancePreference.match(List.of(new DistancePreference.Ranked(1,1800,8)),null,true).multiplier());
        var r=PriorRaceScore.calculate(List.of(),2023,2026,BigDecimal.TEN,2,1800,List.of());
        assertEquals(new BigDecimal("29.00"),r.total());
        assertNull(PriorRaceScore.calculate(List.of(),null,2026,BigDecimal.TEN,2,1800,List.of()).total());
        assertNull(PriorRaceScore.calculate(List.of(),2023,2026,BigDecimal.TEN,0,1800,List.of()).total());
    }
    @Test void disqualificationCanProduceNegativeScoreAndAgeFollowsRule() {
        var r=PriorRaceScore.calculate(List.of(Map.of("race_score",-20,"outcome","DQ")),2011,2026,BigDecimal.valueOf(-20),1,1500,List.of());
        assertEquals(-2,r.agePoints());
        assertEquals(new BigDecimal("-22.00"),r.horse());
        assertEquals(new BigDecimal("-38.00"),r.total());
        assertEquals(25,PriorRaceScore.agePoints(2023,2026));
    }
    @Test void overlappingToleranceUsesHighestRank() {
        var r=List.of(new DistancePreference.Ranked(1,1600,12),new DistancePreference.Ranked(2,1800,10));
        assertEquals(1,DistancePreference.match(r,1800,false).rank());
        assertEquals(2,DistancePreference.match(r,2050,true).rank());
    }
    @Test void numericSortKeys() {
        assertEquals(10,PriorRaceScore.numeric("10"));
        assertNull(PriorRaceScore.numeric("失格"));
    }
}
