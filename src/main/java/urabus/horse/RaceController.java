package urabus.horse;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Controller
public class RaceController {
    private final RaceRepository repo; private final SyncSettings cfg;
    RaceController(RaceRepository repo,SyncSettings cfg){this.repo=repo;this.cfg=cfg;}
    @GetMapping("/")
    String dashboard(Model m){
        var today=LocalDate.now(SyncJob.JST);var end=today.plusDays(6);
        var meetings=repo.meetings(today,end);
        m.addAttribute("today",today);m.addAttribute("end",end);m.addAttribute("meetings",meetings);
        m.addAttribute("raceCount",meetings.stream().mapToLong(x->((Number)x.get("race_count")).longValue()).sum());
        m.addAttribute("courseCount",meetings.stream().map(x->x.get("racecourse")).distinct().count());
        m.addAttribute("coverage",repo.coverage());m.addAttribute("jobs",repo.jobs());m.addAttribute("syncEnabled",cfg.enabled());
        return "dashboard";
    }
    @GetMapping("/schedule")
    String schedule(@RequestParam(name="date",required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,Model m){
        if(date==null)date=LocalDate.now(SyncJob.JST);
        var end=date.plusDays(6);
        m.addAttribute("date",date);m.addAttribute("end",end);m.addAttribute("prev",date.minusDays(7));m.addAttribute("next",date.plusDays(7));
        m.addAttribute("meetings",repo.meetings(date,end));m.addAttribute("races",repo.races(date,end));return "schedule";
    }
    @GetMapping("/race/{origin}/{id}")
    String race(@PathVariable("origin") String origin,@PathVariable("id") String id,Model m){
        Map<String,Object> race;
        try{race=repo.detail(origin,id);}catch(NumberFormatException e){throw new ResponseStatusException(HttpStatus.NOT_FOUND);}
        if(race==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        LocalDate date=LocalDate.parse(race.get("race_date").toString());
        var rows=new ArrayList<Map<String,Object>>();
        for(var entry:repo.entries(origin,id)){
            var row=new LinkedHashMap<String,Object>(entry);
            row.put("score",null);row.put("runs",0);row.put("top3",null);
            if("ENTERED".equals(row.get("status"))){
                var form=Score.evaluate(repo.history(row,date),Objects.toString(race.get("racecourse"),null),RaceRepository.distance(race.get("distance")));
                row.put("score",form.runs()==0?null:form.score());row.put("runs",form.runs());row.put("top3",form.top3Rate());
            }
            rows.add(row);
        }
        rows.sort(Comparator.comparingDouble(r->r.get("score") instanceof Number n?-n.doubleValue():Double.MAX_VALUE));
        m.addAttribute("race",race);m.addAttribute("origin",origin);m.addAttribute("entries",rows);return "race";
    }
}
