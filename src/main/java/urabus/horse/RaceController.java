package urabus.horse;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Controller;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Controller
public class RaceController {
    private final ManualSyncService manual;
    private final JraCalendarRepository calendar; private final FeedSettingsService settings;
    private final RaceRepository repo; private final SyncSettings cfg; private final String syncCron; private final AnnualScheduleService annual;
    RaceController(RaceRepository repo,SyncSettings cfg,@Value("${racing.sync.cron}") String syncCron,AnnualScheduleService annual,JraCalendarRepository calendar,FeedSettingsService settings,ManualSyncService manual){
        this.repo=repo;this.cfg=cfg;this.syncCron=syncCron;this.annual=annual;this.calendar=calendar;this.settings=settings;this.manual=manual;
    }
    @GetMapping("/")
    String dashboard(@RequestParam(name="year",required=false) Integer selectedYear,
                     @RequestParam(name="fromMonth",defaultValue="1") int fromMonth,
                     @RequestParam(name="toMonth",defaultValue="12") int toMonth,
                     @RequestParam(name="rangeFromYear",defaultValue="2020") int rangeFromYear,
                     @RequestParam(name="rangeThroughYear",defaultValue="2026") int rangeThroughYear,Model m){
        var now=ZonedDateTime.now(SyncJob.JST);
        var today=now.toLocalDate();var end=today.plusDays(6);
        var meetings=repo.meetings(today,end);
        var jraMode="jra".equals(settings.current().mode());
        m.addAttribute("jraMode",jraMode);
        m.addAttribute("jraEvents",calendar.find(today,end));
        m.addAttribute("dailyTasks",jraMode?List.of("JRA_CALENDAR","JRA_NEXT_YEAR","JRA_JOCKEYS","JRA_RESULTS","JRA_ENTRIES","JRA_ODDS","HORSE_STATS"):List.of("HORSES","SCHEDULE","RESULTS","TOMORROW_ODDS","HORSE_STATS"));
        m.addAttribute("today",today);m.addAttribute("end",end);m.addAttribute("meetings",meetings);
        m.addAttribute("raceCount",meetings.stream().mapToLong(x->((Number)x.get("race_count")).longValue()).sum());
        m.addAttribute("courseCount",meetings.stream().map(x->x.get("racecourse")).distinct().count());
        var jobs=repo.jobs();
        var jobsByTask=new LinkedHashMap<String,Map<String,Object>>();
        for(var job:jobs)jobsByTask.put(Objects.toString(job.get("task")),job);
        var firstTask=jobsByTask.get(jraMode?"JRA_CALENDAR":"HORSES");
        m.addAttribute("lastSyncAt",firstTask==null?"未実行":Objects.toString(firstTask.get("started_jst"),"未実行"));
        m.addAttribute("nextSyncAt",SyncSchedule.displayNext(cfg.enabled(),syncCron,now));
        m.addAttribute("syncScheduleEnabled",SyncSchedule.enabled(cfg.enabled(),syncCron));
        m.addAttribute("coverage",repo.coverage());
        m.addAttribute("jobsByTask",jobsByTask);
        m.addAttribute("annualJob",jobsByTask.get(AnnualScheduleService.TASK));
        m.addAttribute("annualRunning",annual.isRunning());
        m.addAttribute("annualConfigured",annual.feedConfigured());
        m.addAttribute("annualMinYear",AnnualScheduleService.FIRST_YEAR);
        m.addAttribute("annualMaxYear",today.getYear()+1);
        if(!AnnualScheduleService.validRange(rangeFromYear,rangeThroughYear,today.getYear())){
            rangeFromYear=Math.min(2020,today.getYear());rangeThroughYear=Math.min(2026,today.getYear());
        }
        m.addAttribute("rangeFromYear",rangeFromYear);
        m.addAttribute("rangeThroughYear",rangeThroughYear);
        m.addAttribute("rangeMaxYear",today.getYear());
        int coverageYear=selectedYear!=null&&AnnualScheduleService.validYear(selectedYear,today.getYear())?selectedYear:today.getYear();
        if(!AnnualScheduleService.validPeriod(fromMonth,toMonth)){fromMonth=1;toMonth=12;}
        m.addAttribute("annualSelectedYear",coverageYear);
        m.addAttribute("annualFromMonth",fromMonth);
        m.addAttribute("annualToMonth",toMonth);
        m.addAttribute("monthlyCoverageYear",coverageYear);
        m.addAttribute("monthlyFinalCounts",repo.monthlyFinalCounts(coverageYear));
        m.addAttribute("syncEnabled",cfg.enabled());
        m.addAttribute("manualStatus",manual.status());
        m.addAttribute("manualNarEnabled",manual.narEnabled());
        return "dashboard";
    }
    @GetMapping("/schedule")
    String schedule(@RequestParam(name="date",required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,
                    @RequestParam(name="view",defaultValue="month") String view,Model m){
        var today=LocalDate.now(SyncJob.JST);
        var period=SchedulePeriod.of(view,date==null?today:date);
        m.addAttribute("view",period.view());
        m.addAttribute("anchor",period.anchor());
        m.addAttribute("date",period.start());
        m.addAttribute("end",period.end());
        m.addAttribute("prev",period.previous());
        m.addAttribute("next",period.next());
        m.addAttribute("today",today);
        m.addAttribute("meetings",repo.meetings(period.start(),period.end()));
        m.addAttribute("races",repo.races(period.start(),period.end()));
        m.addAttribute("jraEvents",calendar.find(period.start(),period.end()));
        m.addAttribute("jraMode","jra".equals(settings.current().mode()));
        return "schedule";
    }
    @org.springframework.transaction.annotation.Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    @GetMapping("/race/{origin}/{id}")
    String race(@PathVariable("origin") String origin,@PathVariable("id") String id,
                @RequestParam(name="view",defaultValue="month") String view,
                @RequestParam(name="date",required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate scheduleDate,
                @RequestParam(name="fragment",defaultValue="false") boolean fragment,Model m){
        Map<String,Object> race;
        try{race=repo.detail(origin,id);}catch(NumberFormatException e){throw new ResponseStatusException(HttpStatus.NOT_FOUND);}
        if(race==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        LocalDate date=LocalDate.parse(race.get("race_date").toString());
        var rows=new ArrayList<Map<String,Object>>();
        String course=Objects.toString(race.get("racecourse"),null);
        String region=Objects.toString(race.get("region"),"UNKNOWN");
        Integer raceNumber=PriorRaceScore.numeric(race.get("number"));
        var jockeyCache=new HashMap<String,RaceRepository.JockeyHistory>();
        var jockeyDistances=new HashMap<String,List<Map<String,Object>>>();
        Integer raceDistance=RaceRepository.distance(race.get("distance"));
        for(var entry:repo.entries(origin,id)){
            var row=new LinkedHashMap<String,Object>(entry);
            var history=repo.priorHorseRuns(Objects.toString(row.get("identity_key"),null),date,course,raceNumber);
            String jockey=Objects.toString(row.get("jockey"),"").strip();
            if(!jockeyCache.containsKey(jockey))
                jockeyCache.put(jockey,repo.priorJockeyHistory(jockey,region,date,course,raceNumber));
            var jockeyHistory=jockeyCache.get(jockey);
            Integer birthYear=row.get("birth_year") instanceof Number n?n.intValue():null;
            var jd=jockeyDistances.computeIfAbsent(jockey,key->repo.priorJockeyDistances(key,region,date,course,raceNumber));
            var score=PriorRaceScore.calculate(history,birthYear,date.getYear(),jockeyHistory.total(),jockeyHistory.starts(),raceDistance,jd);
            row.put("score",score.total()); row.put("horseExpectation",score.horse());
            row.put("horseWeighted",score.horseWeighted()); row.put("horseRaceTotal",score.horseRaceTotal());
            row.put("horseAge",score.agePoints()==null?null:date.getYear()-birthYear);
            row.put("horseWins",score.wins()); row.put("horseDisqualifications",score.disqualifications());
            row.put("jockeyExpectation",score.jockey()); row.put("jockeyAverage",score.jockeyAverage());
            row.put("jockeyWeighted",score.jockeyWeighted());
            row.put("horseDistances",DistancePreference.label(score.horseDistances()));
            row.put("jockeyDistances",DistancePreference.label(score.jockeyDistances()));
            row.put("horseDistanceRank",score.horseMatch().rank()); row.put("horseMultiplier",score.horseMatch().multiplier());
            row.put("jockeyDistanceRank",score.jockeyMatch().rank()); row.put("jockeyMultiplier",score.jockeyMatch().multiplier());
            row.put("jockeyStarts",score.jockeyStarts()); row.put("horseRaceAverage",score.horseRaceAverage());
            row.put("jockeyScoredRuns",jockeyHistory.scoredRuns()); row.put("jockeyWins",jockeyHistory.wins());
            row.put("jockeyDisqualifications",jockeyHistory.disqualifications());
            row.put("agePoints",score.agePoints()); row.put("runs",score.runs());
            row.put("scoredRuns",score.scoredRuns()); row.put("top3",score.top3());
            var speeds=RaceSpeed.summarize(history);
            row.put("maxSpeed",speeds.maximum());
            row.put("averageSpeed",speeds.average());
            row.put("oddsKey",RaceSpeed.odds(row.get("odds")));
            row.put("history",history); row.put("numberKey",PriorRaceScore.numeric(row.get("number")));
            row.put("finishKey",PriorRaceScore.numeric(row.get("finish")));
            rows.add(row);
        }
        RaceSpeed.assignRanks(rows);
        rows.sort(Comparator.comparing((Map<String,Object> r)->(Integer)r.get("numberKey"),Comparator.nullsLast(Comparator.naturalOrder())));
        m.addAttribute("scheduleView","week".equals(view)?"week":"month");
        m.addAttribute("scheduleDate",scheduleDate==null?date:scheduleDate);
        m.addAttribute("race",race);m.addAttribute("origin",origin);m.addAttribute("entries",rows);return fragment?"race-detail :: content":"race";
    }
}
