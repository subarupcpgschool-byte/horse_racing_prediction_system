package urabus.horse;

import java.math.BigDecimal;
import java.util.*;

/** Dense ranks over exact recorded metre distances; tolerance is used only for the target race. */
final class DistancePreference {
    private DistancePreference(){}
    record Ranked(int rank,int meters,long points) {}
    record Match(int rank,BigDecimal multiplier) {}
    static List<Ranked> rank(List<Map<String,Object>> rows) {
        Map<Integer,Long> totals=new HashMap<>();
        for(var row:rows) {
            if(row.get("distance_m") instanceof Number d && d.intValue()>0 &&
               row.get("distance_points") instanceof Number p && p.longValue()>=0)
                totals.merge(d.intValue(),p.longValue(),Long::sum);
        }
        var entries=new ArrayList<>(totals.entrySet());
        entries.sort(Map.Entry.<Integer,Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        var result=new ArrayList<Ranked>();
        Long previous=null;
        int rank=0;
        for(var e:entries) {
            if(!Objects.equals(previous,e.getValue())) {
                rank++;previous=e.getValue();
            }
            if(rank>3)break;
            result.add(new Ranked(rank,e.getKey(),e.getValue()));
        }
        return List.copyOf(result);
    }
    static Match match(List<Ranked> ranked,Integer meters,boolean jockey) {
        int rank=0;
        if(meters!=null&&meters>0)
            for(var r:ranked)if(Math.abs((long)meters-r.meters())<=250&&(rank==0||r.rank()<rank))rank=r.rank();
        String multiplier=jockey?switch(rank){case 1->"1.5";case 2->"1.4";case 3->"1.2";default->"1.0";}:
                switch(rank){case 1->"3.0";case 2->"2.0";case 3->"1.5";default->"1.0";};
        return new Match(rank,new BigDecimal(multiplier));
    }
    static String label(List<Ranked> ranked) {
        if(ranked.isEmpty())return "未集計";
        return String.join(" / ",ranked.stream().map(r->r.rank()+"位: "+r.meters()+"m ("+r.points()+"点)").toList());
    }
}
