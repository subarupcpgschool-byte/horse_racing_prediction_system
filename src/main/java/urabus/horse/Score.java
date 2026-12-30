package urabus.horse;
import java.util.*;
/** Descriptive score, not a calibrated win probability. Only completed earlier races enter the calculation. */
public final class Score {
    public record Run(int finish,String course,Integer distance) {}
    public record Form(int runs,double score,Double top3Rate) {}
    private static double shrunk(List<Run> r){
        return (r.stream().mapToDouble(x->x.finish()==1?1:x.finish()<=3?.75:x.finish()<=5?.45:.15).sum()+1.5)/(r.size()+3);
    }
    public static Form evaluate(List<Run> runs,String course,Integer distance){
        if(runs.isEmpty())return new Form(0,50,null);
        var track=runs.stream().filter(r->Objects.equals(r.course(),course)).toList();
        var dist=runs.stream().filter(r->distance!=null&&r.distance()!=null&&Math.abs(r.distance()-distance)<=200).toList();
        double score=100*(.6*shrunk(runs)+.2*shrunk(track)+.2*shrunk(dist));
        return new Form(runs.size(),Math.round(score*10)/10.0,Math.round(1000.0*runs.stream().filter(r->r.finish()<=3).count()/runs.size())/10.0);
    }
    private Score(){}
}
