package urabus.horse;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.*;

@Repository
public class HorseListRepository {
    public static final int PAGE_SIZE = 30;
    private final JdbcTemplate db;

    HorseListRepository(JdbcTemplate db) { this.db = db; }

    public record Page(List<Map<String,Object>> rows,long total,long page,long pageCount,long first,long last) {}

    private static String from(boolean ready){return " FROM racing_app."+HorseSnapshotState.horseList(ready)+" s ";}
    private static final String WHERE = """
        WHERE (? OR retired IS DISTINCT FROM true)
          AND (? OR s.overseas IS DISTINCT FROM true)
          AND (? = '' OR strpos(lower(name),lower(?)) > 0)
        """;

    static String sortColumn(String sort) {
        return switch (sort == null ? "" : sort) {
            case "wins" -> "wins";
            case "expectation" -> "expectation";
            default -> "win_rate";
        };
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page find(String query,boolean includeRetired,boolean includeOverseas,String sort,String direction,long requestedPage) {
        String q=query==null?"":query.strip();
        if(q.length()>100)q=q.substring(0,100);
        boolean ready=identityInitialized();
        String from=from(ready);
        Long count=db.queryForObject("SELECT count(*) "+from+WHERE,
            Long.class,includeRetired,includeOverseas,q,q);
        long total=count==null?0:count;
        long pageCount=Math.max(1,(total+PAGE_SIZE-1)/PAGE_SIZE);
        long page=Math.max(1,Math.min(requestedPage,pageCount));
        long offset=(page-1)*PAGE_SIZE;
        String order=sortColumn(sort)+" "+("asc".equals(direction)?"ASC":"DESC")+" NULLS LAST, identity_key ASC";
        int currentYear=LocalDate.now(SyncJob.JST).getYear();
        var rows=db.queryForList("""
            SELECT identity_key,name,retired,s.overseas,sex,alias_count,birth_year,starts,wins,win_rate,
                   CASE WHEN birth_year IS NOT NULL AND birth_year BETWEEN 1800 AND ? THEN ?-birth_year END AS age,
                   body_weight,body_weight_date,jockeys,expectation,total_score,scored_runs,race_average,age_points,preferred_distances,
                   CASE WHEN has_nar THEN 'NAR' ELSE 'OTHER' END AS competition
            """+from+WHERE+" ORDER BY "+order+" LIMIT ? OFFSET ?",
            currentYear,currentYear,
            includeRetired,includeOverseas,q,q,PAGE_SIZE,offset);
        addPageHistory(rows,ready);
        return new Page(rows,total,page,pageCount,total==0?0:offset+1,offset+rows.size());
    }

    // Only load the indexed, deduplicated history for the 30 horses on this page.
    private void addPageHistory(List<Map<String,Object>> rows,boolean ready){
        if(rows.isEmpty())return;
        Object[] identities=rows.stream().map(r->r.get("identity_key")).toArray();
        String placeholders=String.join(",",Collections.nCopies(identities.length,"?"));
        var history=db.queryForList("""
            SELECT identity_key,race_date,finish_rank,outcome,race_time,distance_m
            FROM racing_app.%s WHERE identity_key IN (%s)
              AND outcome IN ('RANK','DQ','NONFINISH')
            ORDER BY identity_key,race_date,CASE WHEN race_number ~ '^[0-9]{1,3}$' THEN race_number::integer END NULLS LAST,unique_race
            """.formatted(HorseSnapshotState.history(ready),placeholders),identities);
        var grouped=new HashMap<Object,List<Map<String,Object>>>();
        for(var run:history)grouped.computeIfAbsent(run.get("identity_key"),key->new ArrayList<>()).add(run);
        for(var horse:rows){
            var runs=grouped.getOrDefault(horse.get("identity_key"),List.of());
            var speeds=RaceSpeed.summarize(runs);
            horse.put("history",runs);
            horse.put("maxSpeed",speeds.maximum());
            horse.put("averageSpeed",speeds.average());
            horse.put("disqualifications",runs.stream().filter(r->"DQ".equals(r.get("outcome"))).count());
        }
    }

    public Map<String,Object> detail(String identity){
        boolean ready=identityInitialized();
        String table="racing_app."+HorseSnapshotState.horseList(ready);
        var rows=ready?db.queryForList("SELECT * FROM "+table+" WHERE identity_key=COALESCE((SELECT identity_key FROM racing_app.horse_identity_map WHERE raw_identity_key=?),?)",identity,identity)
            :db.queryForList("SELECT * FROM "+table+" WHERE identity_key=?",identity);
        return rows.isEmpty()?null:rows.getFirst();
    }
    public List<Map<String,Object>> history(String identity){
        if(!identityInitialized())return legacyHistory(identity);
        return db.queryForList("""
            SELECT race_date,racecourse,race_number,race_name,surface,distance_m,horse_number,jockey,finish,finish_rank,
                   outcome,race_time,body_weight,odds,race_score,region
            FROM racing_app.race_start_history_v7 WHERE identity_key=?
            ORDER BY race_date DESC,CASE WHEN race_number ~ '^[0-9]{1,3}$' THEN race_number::integer END DESC NULLS LAST,unique_race
            """,identity);
    }
    private List<Map<String,Object>> legacyHistory(String identity){
        // Restrict the existing indexed history to one horse before enriching the rows.
        return db.queryForList("""
            WITH h AS MATERIALIZED (SELECT * FROM racing_app.race_start_history_v6 WHERE identity_key=?)
            SELECT h.race_date,h.racecourse,h.race_number,COALESCE(lr.race_name,fr.race_name) AS race_name,
                   COALESCE(lr.race_type,fr.surface) AS surface,h.distance_m,
                   COALESCE(rr.horse_number_raw,fe.horse_number::text) AS horse_number,h.jockey,h.finish,h.finish_rank,h.outcome,h.race_time,
                   COALESCE(CASE WHEN rr.body_weight_raw ~ '^[0-9]{1,4}([.][0-9]{1,2})?$' THEN NULLIF(rr.body_weight_raw::numeric,0) END,fe.body_weight) AS body_weight,
                   COALESCE(rr.odds_raw,fe.odds) AS odds,h.race_score,h.region
            FROM h
            LEFT JOIN horse_racing.races lr ON lr.race_id=CASE WHEN h.unique_race LIKE 'H:%' THEN substring(h.unique_race FROM 3)::bigint END
            LEFT JOIN horse_racing.race_results rr ON rr.race_id=lr.race_id AND rr.horse_id=CASE WHEN h.identity_key LIKE 'H:%' THEN substring(h.identity_key FROM 3)::bigint END
            LEFT JOIN racing_app.races fr ON fr.provider=CASE WHEN h.unique_race LIKE 'F:%' THEN (substring(h.unique_race FROM 3)::jsonb)->>0 END
               AND fr.race_key=CASE WHEN h.unique_race LIKE 'F:%' THEN (substring(h.unique_race FROM 3)::jsonb)->>1 END
            LEFT JOIN LATERAL (
               SELECT e.horse_number,r.body_weight,COALESCE(r.final_odds,n.win_odds)::text AS odds
               FROM racing_app.entries e JOIN racing_app.horses f USING(provider,horse_key)
               LEFT JOIN racing_app.results r USING(provider,race_key,horse_key)
               LEFT JOIN racing_app.nar_win_odds n ON e.provider='nar' AND n.race_key=e.race_key AND n.horse_number=e.horse_number
               WHERE e.provider=fr.provider AND e.race_key=fr.race_key
                 AND CASE WHEN h.identity_key LIKE 'H:%' THEN f.legacy_horse_id=substring(h.identity_key FROM 3)::bigint
                          WHEN h.identity_key LIKE 'F:%' THEN f.provider=(substring(h.identity_key FROM 3)::jsonb)->>0
                               AND f.horse_key=(substring(h.identity_key FROM 3)::jsonb)->>1 ELSE false END
               ORDER BY (r.finish_raw=h.finish) DESC NULLS LAST,e.horse_number LIMIT 1
            ) fe ON true
            ORDER BY h.race_date DESC,CASE WHEN h.race_number ~ '^[0-9]{1,3}$' THEN h.race_number::integer END DESC NULLS LAST,h.unique_race
            """,identity);
    }
    public boolean identityInitialized(){return HorseSnapshotState.ready(db);}
    @Transactional
    public void refresh() {
        var profiles=db.query("""
            SELECT raw_identity_key,name,birth_year,sex,overseas,first_date,last_date,jra_id,nar_id
            FROM racing_app.horse_identity_profiles
            """,(rs,n)->new HorseIdentityMatcher.Profile(rs.getString("raw_identity_key"),rs.getString("name"),
                rs.getObject("birth_year",Integer.class),rs.getString("sex"),rs.getObject("overseas",Boolean.class),
                rs.getObject("first_date",LocalDate.class),rs.getObject("last_date",LocalDate.class),
                rs.getString("jra_id"),rs.getString("nar_id")));
        var mapping=HorseIdentityMatcher.match(profiles);
        db.update("DELETE FROM racing_app.horse_identity_map");
        var aliases=mapping.entrySet().stream().filter(e->!e.getKey().equals(e.getValue())).toList();
        db.batchUpdate("INSERT INTO racing_app.horse_identity_map(raw_identity_key,identity_key) VALUES (?,?)",
            aliases,1000,(ps,entry)->{ps.setString(1,entry.getKey());ps.setString(2,entry.getValue());});
        // One transaction publishes the identity map and all three consistent snapshots together.
        HorseSnapshotState.refresh(db,HorseSnapshotState.HISTORY);
        HorseSnapshotState.refresh(db,HorseSnapshotState.HORSES);
        HorseSnapshotState.refresh(db,HorseSnapshotState.JOCKEYS);
    }
}
