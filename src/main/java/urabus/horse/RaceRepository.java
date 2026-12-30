package urabus.horse;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RaceRepository {
    private final JdbcTemplate db; private final SyncSettings cfg;
    RaceRepository(JdbcTemplate db,SyncSettings cfg){this.db=db;this.cfg=cfg;}
    private static final String UNION="""
       SELECT 'LIVE' AS origin, race_key AS id, race_date, racecourse, race_number::text AS number,
              race_name AS name, surface, distance_m::text AS distance, going, status, start_at
       FROM racing_app.races WHERE provider=? AND race_date BETWEEN ? AND ?
       UNION ALL
       SELECT 'HISTORY', h.race_id::text, h.race_date,h.racecourse,h.race_number_raw,h.race_name,h.race_type,h.distance_raw,h.going,
              'FINAL', NULL::timestamptz
       FROM horse_racing.races h WHERE h.source_id IN (4,5,6) AND h.race_date BETWEEN ? AND ?
       AND NOT EXISTS (SELECT 1 FROM racing_app.races a WHERE a.provider=? AND a.race_date=h.race_date
           AND a.racecourse=h.racecourse AND a.race_number::text=h.race_number_raw)
       """;
    public List<Map<String,Object>> races(LocalDate from,LocalDate to){
        return db.queryForList("SELECT * FROM ("+UNION+") x ORDER BY race_date,racecourse,CASE WHEN number ~ '^[0-9]{1,3}$' THEN number::integer END NULLS LAST LIMIT 4000",
            cfg.provider(),from,to,from,to,cfg.provider());
    }
    public List<Map<String,Object>> meetings(LocalDate from,LocalDate to){
        return db.queryForList("SELECT race_date,racecourse,count(*) AS race_count,count(*) FILTER (WHERE status='FINAL') AS final_count,count(*) FILTER (WHERE status='SCHEDULED') AS scheduled_count FROM ("+UNION+") x GROUP BY race_date,racecourse ORDER BY race_date,racecourse",
            cfg.provider(),from,to,from,to,cfg.provider());
    }
    public List<Map<String,Object>> coverage(){
        return db.queryForList("SELECT d.name,c.latest_race,c.result_rows FROM horse_racing.coverage c JOIN horse_racing.data_sources d USING(source_id) WHERE c.source_id IN (4,5,6,1) ORDER BY c.source_id");
    }
    public List<Map<String,Object>> jobs(){
        return db.queryForList("SELECT DISTINCT ON(task) task,status,records,started_at,finished_at,message FROM racing_app.sync_runs WHERE provider=? ORDER BY task,started_at DESC,id DESC",cfg.provider());
    }
    public Map<String,Object> detail(String origin,String id){
        List<Map<String,Object>> rows;
        if("LIVE".equals(origin)) rows=db.queryForList("""
         SELECT race_key AS id,race_date,racecourse,race_number::text AS number,race_name AS name,
         surface,distance_m::text AS distance,going,status FROM racing_app.races WHERE provider=? AND race_key=?
         """,cfg.provider(),id);
        else if("HISTORY".equals(origin)){
            long key=Long.parseLong(id);
            rows=db.queryForList("""
            SELECT race_id::text AS id,race_date,racecourse,race_number_raw AS number,race_name AS name,
            race_type AS surface,distance_raw AS distance,going,'FINAL' AS status FROM horse_racing.races WHERE race_id=? AND source_id IN(4,5,6)
            """,key);
        }else return null;
        return rows.isEmpty()?null:rows.getFirst();
    }
    public List<Map<String,Object>> entries(String origin,String id){
        if("LIVE".equals(origin))return db.queryForList("""
          SELECT e.horse_key,h.legacy_horse_id,h.name,e.frame_number::text AS frame,e.horse_number::text AS number,e.jockey,e.trainer,
          e.status,h.sire_name,h.dam_name,o.win_odds::text AS odds,o.observed_at,r.finish_raw AS finish
          FROM racing_app.entries e JOIN racing_app.horses h USING(provider,horse_key)
          LEFT JOIN racing_app.results r USING(provider,race_key,horse_key)
          LEFT JOIN LATERAL (SELECT win_odds,observed_at FROM racing_app.odds o WHERE o.provider=e.provider AND o.race_key=e.race_key
          AND o.horse_key=e.horse_key ORDER BY observed_at DESC LIMIT 1) o ON true
          WHERE e.provider=? AND e.race_key=? ORDER BY e.horse_number NULLS LAST,h.name
          """,cfg.provider(),id);
        return db.queryForList("""
          SELECT h.horse_id AS legacy_horse_id,h.horse_name AS name,NULL::text AS frame,r.horse_number_raw AS number,r.jockey,r.trainer,
          'ENTERED' AS status,r.odds_raw AS odds,r.finish_raw AS finish,
          s.horse_name AS sire_name,d.horse_name AS dam_name
          FROM horse_racing.race_results r JOIN horse_racing.horses h USING(horse_id)
          LEFT JOIN horse_racing.pedigree ps ON ps.horse_id=h.horse_id AND ps.relationship='sire'
          LEFT JOIN horse_racing.horses s ON s.horse_id=ps.parent_horse_id
          LEFT JOIN horse_racing.pedigree pd ON pd.horse_id=h.horse_id AND pd.relationship='dam'
          LEFT JOIN horse_racing.horses d ON d.horse_id=pd.parent_horse_id
          WHERE r.race_id=? ORDER BY CASE WHEN r.horse_number_raw ~ '^[0-9]{1,3}$' THEN r.horse_number_raw::integer END NULLS LAST,h.horse_name
          """,Long.parseLong(id));
    }
    public List<Score.Run> history(Map<String,Object> entry,LocalDate before){
        Object legacy=entry.get("legacy_horse_id"), horse=entry.get("horse_key");
        // Verified IDs only; no automatic merge on a shared horse name.
        var rows=db.queryForList("""
           SELECT * FROM (
             SELECT h.race_date,h.racecourse,h.distance_raw AS distance,r.finish_raw FROM horse_racing.race_results r
             JOIN horse_racing.races h USING(race_id)
             WHERE r.horse_id=CAST(? AS bigint) AND h.race_date<? AND r.finish_raw ~ '^[0-9]{1,2}$'
             AND NOT EXISTS (SELECT 1 FROM racing_app.races a JOIN racing_app.results ar USING(provider,race_key)
              WHERE a.provider=? AND ar.horse_key=CAST(? AS text) AND a.race_date=h.race_date AND a.racecourse=h.racecourse
              AND a.race_number::text=h.race_number_raw)
             UNION ALL
             SELECT a.race_date,a.racecourse,a.distance_m::text,r.finish_raw FROM racing_app.results r JOIN racing_app.races a USING(provider,race_key)
             WHERE r.provider=? AND r.horse_key=CAST(? AS text) AND a.race_date<? AND a.status='FINAL' AND r.finish_raw ~ '^[0-9]{1,2}$'
           ) x WHERE CASE WHEN finish_raw ~ '^[0-9]{1,2}$' THEN finish_raw::integer>0 ELSE false END ORDER BY race_date DESC LIMIT 10
           """,legacy,before,cfg.provider(),horse,cfg.provider(),horse,before);
        return rows.stream().map(r->new Score.Run(Integer.parseInt(r.get("finish_raw").toString()),Objects.toString(r.get("racecourse"),null),distance(r.get("distance")))).toList();
    }
    static Integer distance(Object d){
        if(d==null)return null;String s=d.toString().trim().replaceAll("[mMｍＭ\\s]","");
        try{return Integer.valueOf(s);}catch(NumberFormatException e){return null;}
    }
}
