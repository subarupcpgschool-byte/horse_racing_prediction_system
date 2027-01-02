package urabus.horse;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Highest historical whole-course average speed, not a measured instantaneous top speed. */
final class RaceSpeed {
    private static final Pattern MINUTES=Pattern.compile("([0-9]{1,2}):([0-9]{1,2}(?:\\.[0-9]{1,3})?)");
    private static final Pattern SECONDS=Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{1,3})");
    private RaceSpeed(){}
    static BigDecimal seconds(Object raw){
        if(raw==null)return null;
        String s=Normalizer.normalize(raw.toString(),Normalizer.Form.NFKC).strip();
        var m=MINUTES.matcher(s);
        BigDecimal time;
        if(m.matches()){
            BigDecimal sec=new BigDecimal(m.group(2));
            if(sec.compareTo(BigDecimal.valueOf(60))>=0)return null;
            time=BigDecimal.valueOf(Long.parseLong(m.group(1))*60).add(sec);
        }else if(SECONDS.matcher(s).matches()) time=new BigDecimal(s);
        else return null; // do not guess the units of an unlabelled integer
        return time.signum()>0?time:null;
    }
    record Summary(BigDecimal maximum,BigDecimal average){}
    static Summary summarize(List<Map<String,Object>> history){
        BigDecimal best=null,total=BigDecimal.ZERO;
        int count=0;
        for(var run:history){
            if(!"RANK".equals(run.get("outcome")))continue;
            Integer meters=RaceRepository.distance(run.get("distance_m"));
            BigDecimal seconds=seconds(run.get("race_time"));
            if(meters==null||seconds==null)continue;
            BigDecimal speed=BigDecimal.valueOf(meters).multiply(new BigDecimal("3.6")).divide(seconds,12,RoundingMode.HALF_UP);
            if(best==null||speed.compareTo(best)>0)best=speed;
            total=total.add(speed);
            count++;
        }
        return count==0?new Summary(null,null):new Summary(best.setScale(2,RoundingMode.HALF_UP),total.divide(BigDecimal.valueOf(count),2,RoundingMode.HALF_UP));
    }
    static BigDecimal maximum(List<Map<String,Object>> history){return summarize(history).maximum();}
    static BigDecimal odds(Object raw){
        if(raw==null)return null;
        String s=Normalizer.normalize(raw.toString(),Normalizer.Form.NFKC).strip();
        if(!s.matches("[0-9]{1,8}(?:\\.[0-9]{1,6})?"))return null;
        BigDecimal n=new BigDecimal(s);
        return n.signum()>0?n:null;
    }
    static void assignRanks(List<Map<String,Object>> rows){
        List<Map<String,Object>> ranked=new ArrayList<>();
        for(var row:rows){
            row.put("predictionRank",null);
            String status=Objects.toString(row.get("status"),"");
            String finish=Objects.toString(row.get("finish"),"").strip().toUpperCase(Locale.ROOT);
            if(row.get("maxSpeed") instanceof BigDecimal && !Set.of("SCRATCHED","CANCELLED").contains(status)
                && !Set.of("取","除","取消","除外","出走取消","競走除外","NR","SCR","SCRATCHED","WITHDRAWN","NON RUNNER","NON-RUNNER","CANCELLED").contains(finish))ranked.add(row);
        }
        ranked.sort(Comparator.comparing((Map<String,Object> r)->(BigDecimal)r.get("maxSpeed")).reversed());
        BigDecimal previous=null;int rank=0;
        for(int i=0;i<ranked.size();i++){
            var row=ranked.get(i);
            BigDecimal speed=(BigDecimal)row.get("maxSpeed");
            if(previous==null||previous.compareTo(speed)!=0)rank=i+1;
            row.put("predictionRank",rank);
            previous=speed;
        }
    }
}
