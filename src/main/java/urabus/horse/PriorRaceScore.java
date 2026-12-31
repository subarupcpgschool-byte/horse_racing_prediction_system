package urabus.horse;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

/** Point-in-time weighted race scores with independently ranked horse/jockey distance multipliers. */
record PriorRaceScore(BigDecimal horse, BigDecimal horseRaceAverage, BigDecimal horseRaceTotal, Integer agePoints,
                      BigDecimal horseWeighted, BigDecimal jockey, long jockeyStarts, BigDecimal jockeyAverage,
                      BigDecimal jockeyWeighted, BigDecimal total, int runs, int scoredRuns, int wins,
                      int disqualifications, BigDecimal top3, List<DistancePreference.Ranked> horseDistances,
                      List<DistancePreference.Ranked> jockeyDistances, DistancePreference.Match horseMatch,
                      DistancePreference.Match jockeyMatch) {
    static Integer agePoints(Integer birthYear,int targetYear) {
        if(birthYear==null||birthYear<1800||birthYear>targetYear)return null;
        return switch(targetYear-birthYear) {
            case 0 -> 10;
            case 1 -> 15;
            case 2 -> 18;
            case 3 -> 25;
            default -> 20-2*(targetYear-birthYear-4);
        };
    }
    static PriorRaceScore calculate(List<Map<String,Object>> history, Integer birthYear,int targetYear,
                                    BigDecimal jockeyTotal,long jockeyStarts,Integer distance,
                                    List<Map<String,Object>> jockeyDistanceRows) {
        BigDecimal sum=BigDecimal.ZERO;
        int scored=0, top=0, wins=0, disqualifications=0;
        for(var run:history) {
            if(run.get("race_score") instanceof Number n) {
                sum=sum.add(new BigDecimal(n.toString())); scored++;
            }
            if(run.get("finish_rank") instanceof Number n && n.intValue()>0 && n.intValue()<=3) {
                top++; if(n.intValue()==1)wins++;
            }
            if("DQ".equals(run.get("outcome")))disqualifications++;
        }
        BigDecimal raceAverage=scored==0?null:sum.divide(BigDecimal.valueOf(scored),MathContext.DECIMAL128);
        Integer age=agePoints(birthYear,targetYear);
        BigDecimal horse=raceAverage==null&&age==null?null:
            (raceAverage==null?BigDecimal.ZERO:raceAverage).add(age==null?BigDecimal.ZERO:BigDecimal.valueOf(age));
        BigDecimal jockeyAverage=jockeyTotal==null||jockeyStarts<=0?null:
            jockeyTotal.divide(BigDecimal.valueOf(jockeyStarts),MathContext.DECIMAL128);
        var hd=DistancePreference.rank(history);
        var jd=DistancePreference.rank(jockeyDistanceRows);
        var hm=DistancePreference.match(hd,distance,false);
        var jm=DistancePreference.match(jd,distance,true);
        BigDecimal horseContribution=horse==null?null:horse.multiply(hm.multiplier());
        BigDecimal jockeyContribution=jockeyAverage==null?null:jockeyAverage.multiply(jm.multiplier()).multiply(new BigDecimal("0.80"));
        BigDecimal total=horseContribution==null||jockeyContribution==null?null:horseContribution.add(jockeyContribution);
        BigDecimal top3=history.isEmpty()?null:BigDecimal.valueOf(100L*top).divide(BigDecimal.valueOf(history.size()),1,RoundingMode.HALF_UP);
        return new PriorRaceScore(round(horse),round(raceAverage),scored==0?null:sum,age,round(horseContribution),
            round(jockeyTotal),jockeyStarts,round(jockeyAverage),round(jockeyContribution),round(total),
            history.size(),scored,wins,disqualifications,top3,hd,jd,hm,jm);
    }
    private static BigDecimal round(BigDecimal n){return n==null?null:n.setScale(2,RoundingMode.HALF_UP);}
    static Integer numeric(Object value) {
        if(value==null)return null;
        String s=value.toString().strip();
        return s.matches("[0-9]{1,3}") && Integer.parseInt(s)>0?Integer.valueOf(s):null;
    }
}
