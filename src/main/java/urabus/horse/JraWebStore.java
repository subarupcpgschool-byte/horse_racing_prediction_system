package urabus.horse;

import java.time.*;
import java.util.*;
import java.math.BigDecimal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Writes one race atomically. Historic source tables remain read-only. */
@Service
class JraWebStore {
    private final JdbcTemplate db;
    private final FeedWriter writer;
    private final SyncSettings cfg;
    JraWebStore(JdbcTemplate db,FeedWriter writer,SyncSettings cfg){this.db=db;this.writer=writer;this.cfg=cfg;}
    boolean complete(LocalDate date,String token){
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM racing_app.jra_web_imports WHERE provider=? AND result_token=?
             AND odds_complete AND fetched_at >= (CAST(? AS date)+2)::timestamp AT TIME ZONE 'Asia/Tokyo')
            """,Boolean.class,cfg.provider(),token,date));
    }
    record AnnualProgress(UUID generation,int completedMask){}
    // Multi-year imports share the annual checkpoints but never reset a completed year.
    AnnualProgress annualProgress(int year,int targetMask){
        var progress=annualProgressForRange(year);
        if((progress.completedMask() & targetMask)==targetMask){
            var next=new AnnualProgress(UUID.randomUUID(),0);
            db.update("UPDATE racing_app.jra_annual_progress SET generation=?,completed_mask=0 WHERE provider=? AND calendar_year=?",next.generation(),cfg.provider(),year);
            return next;
        }
        return progress;
    }
    AnnualProgress annualProgressForRange(int year){
        db.update("""
            INSERT INTO racing_app.jra_annual_progress(provider,calendar_year,generation)
            VALUES (?,?,?) ON CONFLICT DO NOTHING
            """,cfg.provider(),year,UUID.randomUUID());
        var progress=db.queryForObject("""
            SELECT generation,completed_mask FROM racing_app.jra_annual_progress
            WHERE provider=? AND calendar_year=?
            """,(rs,n)->new AnnualProgress(rs.getObject("generation",UUID.class),rs.getInt("completed_mask")),cfg.provider(),year);
        if(progress==null)throw new IllegalStateException("Annual progress not found");
        return progress;
    }
    void annualMonthDone(int year,UUID generation,int month){
        db.update("""
            UPDATE racing_app.jra_annual_progress SET completed_mask=completed_mask | ?
            WHERE provider=? AND calendar_year=? AND generation=?
            """,1<<(month-1),cfg.provider(),year,generation);
    }
    boolean annualChecked(UUID generation,String token){
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM racing_app.jra_web_imports
            WHERE provider=? AND result_token=? AND annual_generation=?)
            """,Boolean.class,cfg.provider(),token,generation));
    }
    void annualCheckedSave(UUID generation,String token){
        db.update("UPDATE racing_app.jra_web_imports SET annual_generation=? WHERE provider=? AND result_token=?",generation,cfg.provider(),token);
    }
    @Transactional
    public AnnualProgress periodProgress(int year,int fromMonth,int toMonth,int targetMask){
        db.update("""
            INSERT INTO racing_app.jra_period_progress(provider,calendar_year,from_month,to_month,generation)
            VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING
            """,cfg.provider(),year,fromMonth,toMonth,UUID.randomUUID());
        var progress=db.queryForObject("""
            SELECT generation,completed_mask FROM racing_app.jra_period_progress
            WHERE provider=? AND calendar_year=? AND from_month=? AND to_month=?
            """,(rs,n)->new AnnualProgress(rs.getObject("generation",UUID.class),rs.getInt("completed_mask")),cfg.provider(),year,fromMonth,toMonth);
        if(progress==null)throw new IllegalStateException("Period progress not found");
        if((progress.completedMask()&targetMask)==targetMask){
            var next=new AnnualProgress(UUID.randomUUID(),0);
            // Only this completed selection restarts. Other annual/period checkpoints remain intact.
            db.update("DELETE FROM racing_app.jra_period_checks WHERE generation=?",progress.generation());
            db.update("UPDATE racing_app.jra_period_progress SET generation=?,completed_mask=0 WHERE generation=?",next.generation(),progress.generation());
            return next;
        }
        return progress;
    }
    void periodMonthDone(UUID generation,int month){
        db.update("UPDATE racing_app.jra_period_progress SET completed_mask=completed_mask | ? WHERE generation=?",1<<(month-1),generation);
    }
    boolean periodChecked(UUID generation,String token){
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM racing_app.jra_period_checks WHERE generation=? AND result_token=?)
            """,Boolean.class,generation,token));
    }
    void periodCheckedSave(UUID generation,String token){
        db.update("INSERT INTO racing_app.jra_period_checks(generation,result_token) VALUES (?,?) ON CONFLICT DO NOTHING",generation,token);
    }
    @Transactional
    public int save(JraWebParser.Bundle bundle,JraWebParser.Bundle extra,String resultToken){
        var h=bundle.header();
        if(extra!=null&&!extra.header().key().equals(h.key()))throw new IllegalArgumentException("JRA odds/race mismatch");
        var horses=new LinkedHashMap<String,Feed.Horse>();
        var entries=new LinkedHashMap<String,Feed.Entry>();
        for(var x:bundle.horses())horses.put(x.horseKey(),x);
        for(var x:bundle.entries())entries.put(x.horseKey(),x);
        if(extra!=null){
            // Do not allow odds for a different field or an unrecognised horse key.
            if(!entries.keySet().containsAll(extra.entries().stream().map(Feed.Entry::horseKey).toList()))
                throw new IllegalArgumentException("JRA odds field mismatch");
        }
        var matched=new ArrayList<Feed.Horse>();
        for(var x:horses.values()){
            var e=entries.get(x.horseKey());
            // Exact matching race + horse number + name; no merge based only on name.
            var matches=db.queryForList("""
                SELECT DISTINCT rr.horse_id FROM horse_racing.race_results rr JOIN horse_racing.races r USING(race_id)
                JOIN horse_racing.horses h USING(horse_id)
                WHERE r.source_id IN (4,5,6) AND r.race_date=? AND r.racecourse=? AND r.race_number_raw=?
                    AND rr.horse_number_raw=? AND h.horse_name=?
                """,Long.class,h.date(),h.course(),Integer.toString(h.number()),String.valueOf(e.horseNumber()),x.name());
            Long legacy=matches.size()==1?matches.getFirst():null;
            // Never change an established identity based on another ambiguous feed observation.
            var old=db.queryForList("SELECT legacy_horse_id FROM racing_app.horses WHERE provider=? AND horse_key=? AND legacy_horse_id IS NOT NULL",Long.class,cfg.provider(),x.horseKey());
            if(!old.isEmpty())legacy=old.getFirst();
            matched.add(new Feed.Horse(x.horseKey(),x.name(),x.sex(),x.birthYear(),x.registeredOn(),x.sireName(),x.damName(),legacy,x.retired(),x.overseas()));
        }
        writer.horses(matched.toArray(Feed.Horse[]::new));
        var mergedOdds=new LinkedHashMap<String,Feed.Odds>();
        for(var o:bundle.odds())mergedOdds.put(o.horseKey(),o);
        if(extra!=null)for(var o:extra.odds())mergedOdds.put(o.horseKey(),o);
        var allOdds=List.copyOf(mergedOdds.values());
        var race=new Feed.Race(h.key(),h.date(),h.course(),h.number(),h.name(),h.surface(),h.distance(),h.going(),h.start(),
            resultToken==null?"SCHEDULED":"FINAL",List.copyOf(entries.values()),allOdds,false);
        writer.races(new Feed.Race[]{race},h.date(),h.date());
        for(var e:entries.values())if(e.jockey()!=null&&!e.jockey().isBlank())
            db.update("INSERT INTO racing_app.jockey_profiles(region,jockey_name) VALUES ('DOMESTIC',?) ON CONFLICT DO NOTHING",e.jockey());
        if(resultToken!=null){
            Map<String,BigDecimal> prices=new HashMap<>();
            for(var o:allOdds)prices.put(o.horseKey(),o.winOdds());
            var results=bundle.results().stream().map(r->new Feed.Result(r.raceKey(),r.horseKey(),r.finishRaw(),r.raceTime(),r.bodyWeight(),prices.get(r.horseKey()))).toArray(Feed.Result[]::new);
            writer.results(results,h.date(),h.date());
            boolean oddsComplete=entries.values().stream().filter(e->!e.status().equals("SCRATCHED")).allMatch(e->prices.containsKey(e.horseKey()));
            db.update("""
              INSERT INTO racing_app.jra_web_imports(provider,result_token,odds_complete) VALUES (?,?,?)
              ON CONFLICT(provider,result_token) DO UPDATE SET odds_complete=excluded.odds_complete,fetched_at=now()
              """,cfg.provider(),resultToken,oddsComplete);
        }
        return 1;
    }
    @Transactional
    public int jockeyProfiles(List<JraWebParser.JockeyProfile> profiles){
        int count=0;
        for(var j:profiles){
            count+=db.update("""
                INSERT INTO racing_app.jockey_profiles(region,jockey_name,birth_date,retired,retired_on)
                VALUES ('DOMESTIC',?,?,?,?)
                ON CONFLICT(region,jockey_name) DO UPDATE SET
                    birth_date=COALESCE(excluded.birth_date,jockey_profiles.birth_date),
                    retired=COALESCE(excluded.retired,jockey_profiles.retired),
                    retired_on=COALESCE(excluded.retired_on,jockey_profiles.retired_on)
                """,j.name(),j.birth(),j.retiredOn()==null?null:true,j.retiredOn());
        }
        return count;
    }
}
