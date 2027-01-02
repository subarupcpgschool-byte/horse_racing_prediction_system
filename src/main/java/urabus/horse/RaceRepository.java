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
       SELECT CASE WHEN provider='nar' THEN 'NAR' ELSE 'LIVE' END AS origin, race_key AS id, race_date, racecourse, race_number::text AS number,
              race_name AS name, surface, distance_m::text AS distance, going, status, start_at
       FROM racing_app.races WHERE (provider=? OR provider='nar') AND race_date BETWEEN ? AND ?
       UNION ALL
       SELECT 'HISTORY', h.race_id::text, h.race_date,h.racecourse,h.race_number_raw,h.race_name,h.race_type,h.distance_raw,h.going,
              'FINAL', NULL::timestamptz
       FROM horse_racing.races h WHERE h.source_id IN (4,5,6) AND h.race_date BETWEEN ? AND ?
       AND NOT EXISTS (SELECT 1 FROM racing_app.races a WHERE (a.provider=? OR a.provider='nar') AND a.race_date=h.race_date
           AND a.racecourse=h.racecourse AND a.race_number::text=h.race_number_raw)
       """;
    // Exact source names and separately verified overrides; never invent a formal race name.
    private static final String NAME_FIELDS = """
        x.*, COALESCE(n.race_name, CASE WHEN btrim(x.name) NOT IN ('名称未登録','未登録','') THEN btrim(x.name) END,
                    h.race_name, concat_ws(' ',x.racecourse,CASE WHEN x.number IS NOT NULL THEN x.number||'R' END)) AS display_name,
        COALESCE(n.race_name, CASE WHEN btrim(x.name) NOT IN ('名称未登録','未登録','') THEN btrim(x.name) END,
                 h.race_name) IS NOT NULL AS name_verified
        """;
    private static final String NAME_JOINS = """
        LEFT JOIN racing_app.race_names n ON n.race_date=x.race_date AND n.racecourse=x.racecourse AND n.race_number=x.number
        LEFT JOIN racing_app.historical_race_names h ON h.race_date=x.race_date AND h.racecourse=x.racecourse AND h.race_number=x.number
        """;
    public List<Map<String,Object>> races(LocalDate from,LocalDate to){
        return db.queryForList("SELECT "+NAME_FIELDS+" FROM ("+UNION+") x "+NAME_JOINS+" ORDER BY x.race_date,x.racecourse,CASE WHEN x.number ~ '^[0-9]{1,3}$' THEN x.number::integer END NULLS LAST,x.origin,x.id",
            cfg.provider(),from,to,from,to,cfg.provider());
    }
    public List<Map<String,Object>> meetings(LocalDate from,LocalDate to){
        return db.queryForList("SELECT race_date,racecourse,count(*) AS race_count,count(*) FILTER (WHERE status='FINAL') AS final_count,count(*) FILTER (WHERE status='SCHEDULED') AS scheduled_count FROM ("+UNION+") x GROUP BY race_date,racecourse ORDER BY race_date,racecourse",
            cfg.provider(),from,to,from,to,cfg.provider());
    }
    /** Count recorded final races by month, including zero-count months. */
    public List<Map<String,Object>> monthlyFinalCounts(int year){
        LocalDate from=LocalDate.of(year,1,1),to=LocalDate.of(year,12,31);
        return db.queryForList("""
            WITH counted AS (
              SELECT EXTRACT(MONTH FROM race_date)::integer AS month,
                     count(DISTINCT (race_date,racecourse,number)) AS final_count
              FROM (
            """+UNION+"""
              ) x WHERE status='FINAL' GROUP BY 1
            )
            SELECT m.month,COALESCE(c.final_count,0) AS final_count
            FROM generate_series(1,12) AS m(month)
            LEFT JOIN counted c USING(month) ORDER BY m.month
            """,cfg.provider(),from,to,from,to,cfg.provider());
    }
    public List<Map<String,Object>> coverage(){
        return db.queryForList("SELECT d.name,c.latest_race,c.result_rows FROM horse_racing.coverage c JOIN horse_racing.data_sources d USING(source_id) WHERE c.source_id IN (4,5,6,1) ORDER BY c.source_id");
    }
    public List<Map<String,Object>> jobs(){
        return db.queryForList("SELECT DISTINCT ON(task) task,status,records,started_at,finished_at,to_char(started_at AT TIME ZONE 'Asia/Tokyo','YYYY/MM/DD HH24:MI:SS') AS started_jst,message FROM racing_app.sync_runs WHERE provider=? ORDER BY task,started_at DESC,id DESC",cfg.provider());
    }
    public Map<String,Object> detail(String origin,String id){
        List<Map<String,Object>> rows;
        if("LIVE".equals(origin)||"NAR".equals(origin)) rows=db.queryForList("SELECT "+NAME_FIELDS+" FROM ("+"""
         SELECT r.race_key AS id,r.race_date,r.racecourse,r.race_number::text AS number,r.race_name AS name,
         r.surface,r.distance_m::text AS distance,r.going,r.status,
         CASE WHEN r.provider='nar' AND r.surface='ばんえい' THEN 'BANEI' WHEN r.provider='nar' THEN 'NAR' WHEN COALESCE(r.overseas,o.overseas,c.overseas) IS TRUE THEN 'OVERSEAS'
              WHEN COALESCE(r.overseas,o.overseas,c.overseas) IS FALSE THEN 'DOMESTIC' ELSE 'UNKNOWN' END AS region
         FROM racing_app.races r
         LEFT JOIN LATERAL (
           SELECT CASE WHEN bool_and(source_id IN (1,2,3)) THEN true
                       WHEN bool_and(source_id IN (4,5,6)) THEN false END AS overseas
           FROM horse_racing.races h WHERE h.race_date=r.race_date AND h.racecourse=r.racecourse AND h.race_number_raw=r.race_number::text
         ) o ON true
         LEFT JOIN racing_app.race_course_origin c ON c.racecourse=r.racecourse
         WHERE r.provider=? AND r.race_key=?
         """+") x "+NAME_JOINS,"NAR".equals(origin)?"nar":cfg.provider(),id);
        else if("HISTORY".equals(origin)){
            long key=Long.parseLong(id);
            rows=db.queryForList("SELECT "+NAME_FIELDS+" FROM ("+"""
            SELECT race_id::text AS id,race_date,racecourse,race_number_raw AS number,race_name AS name,
            race_type AS surface,distance_raw AS distance,going,'FINAL' AS status,'DOMESTIC' AS region
            FROM horse_racing.races WHERE race_id=? AND source_id IN(4,5,6)
            """+") x "+NAME_JOINS,key);
        }else return null;
        return rows.isEmpty()?null:rows.getFirst();
    }
    public List<Map<String,Object>> entries(String origin,String id){
        boolean ready=HorseSnapshotState.ready(db);
        if("LIVE".equals(origin)||"NAR".equals(origin))return db.queryForList("""
          SELECT e.horse_key,h.legacy_horse_id,h.name,COALESCE(racing_app.horse_sex_label(h.sex),stats.sex) AS sex,COALESCE(stats.birth_year,h.birth_year,legacy.estimated_birth_year::integer) AS birth_year,
          COALESCE(im.identity_key,CASE WHEN h.legacy_horse_id IS NOT NULL THEN 'H:'||h.legacy_horse_id::text
               ELSE 'F:'||jsonb_build_array(h.provider,h.horse_key)::text END) AS identity_key,e.frame_number::text AS frame,e.horse_number::text AS number,e.jockey,e.trainer,
          e.status,h.sire_name,h.dam_name,COALESCE(r.final_odds,nwo.win_odds,o.win_odds)::text AS odds,o.observed_at,r.finish_raw AS finish,r.race_time AS race_time,r.body_weight AS body_weight
          FROM racing_app.entries e JOIN racing_app.horses h USING(provider,horse_key)
          LEFT JOIN horse_racing.horses legacy ON legacy.horse_id=h.legacy_horse_id
          LEFT JOIN racing_app.horse_identity_map im ON SNAPSHOT_READY AND im.raw_identity_key=CASE WHEN h.legacy_horse_id IS NOT NULL THEN 'H:'||h.legacy_horse_id::text ELSE 'F:'||jsonb_build_array(h.provider,h.horse_key)::text END
          LEFT JOIN racing_app.horse_list_stats_v6 stats ON stats.identity_key=COALESCE(im.identity_key,CASE WHEN h.legacy_horse_id IS NOT NULL THEN 'H:'||h.legacy_horse_id::text ELSE 'F:'||jsonb_build_array(h.provider,h.horse_key)::text END)
          LEFT JOIN racing_app.results r USING(provider,race_key,horse_key)
          LEFT JOIN racing_app.nar_win_odds nwo ON e.provider='nar' AND nwo.race_key=e.race_key AND nwo.horse_number=e.horse_number
          LEFT JOIN LATERAL (SELECT win_odds,observed_at FROM racing_app.odds o WHERE o.provider=e.provider AND o.race_key=e.race_key
          AND o.horse_key=e.horse_key ORDER BY observed_at DESC LIMIT 1) o ON true
          WHERE e.provider=? AND e.race_key=? ORDER BY e.horse_number NULLS LAST,h.name
          """.replace("SNAPSHOT_READY",Boolean.toString(ready)).replace(HorseSnapshotState.HORSES,HorseSnapshotState.horseList(ready)),"NAR".equals(origin)?"nar":cfg.provider(),id);
        return db.queryForList("""
          SELECT h.horse_id AS legacy_horse_id,h.horse_name AS name,COALESCE(stats.sex,CASE WHEN h.source_id IN (1,2,3) AND upper(btrim(h.sex))='M' THEN '牝' ELSE racing_app.horse_sex_label(h.sex) END) AS sex,COALESCE(stats.birth_year,h.estimated_birth_year::integer) AS birth_year,COALESCE(im.identity_key,'H:'||h.horse_id::text) AS identity_key,NULL::text AS frame,r.horse_number_raw AS number,r.jockey,r.trainer,
          'ENTERED' AS status,r.odds_raw AS odds,r.finish_raw AS finish,r.race_time_raw AS race_time,r.body_weight_raw AS body_weight,
          s.horse_name AS sire_name,d.horse_name AS dam_name
          FROM horse_racing.race_results r JOIN horse_racing.horses h USING(horse_id)
          LEFT JOIN racing_app.horse_identity_map im ON SNAPSHOT_READY AND im.raw_identity_key='H:'||h.horse_id::text
          LEFT JOIN racing_app.horse_list_stats_v6 stats ON stats.identity_key=COALESCE(im.identity_key,'H:'||h.horse_id::text)
          LEFT JOIN horse_racing.pedigree ps ON ps.horse_id=h.horse_id AND ps.relationship='sire'
          LEFT JOIN horse_racing.horses s ON s.horse_id=ps.parent_horse_id
          LEFT JOIN horse_racing.pedigree pd ON pd.horse_id=h.horse_id AND pd.relationship='dam'
          LEFT JOIN horse_racing.horses d ON d.horse_id=pd.parent_horse_id
          WHERE r.race_id=? ORDER BY CASE WHEN r.horse_number_raw ~ '^[0-9]{1,3}$' THEN r.horse_number_raw::integer END NULLS LAST,h.horse_name
          """.replace("SNAPSHOT_READY",Boolean.toString(ready)).replace(HorseSnapshotState.HORSES,HorseSnapshotState.horseList(ready)),Long.parseLong(id));
    }
    // A known earlier race number at the same course on the same day can be included.
    // Across different courses on the same day, exact ordering is not guaranteed by historical data.
    private static final String CUTOFF = """
        WITH cutoff AS (SELECT CAST(? AS date) AS target_date,CAST(? AS text) AS target_course,CAST(? AS integer) AS target_number)
        """;
    private static final String BEFORE = """
        h.race_date<=c.target_date AND (h.race_date<c.target_date OR
          (h.race_date=c.target_date AND h.racecourse=c.target_course AND
             CASE WHEN h.race_number ~ '^[0-9]{1,3}$' THEN h.race_number::integer END < c.target_number))
        """;
    public List<Map<String,Object>> priorHorseRuns(String identity, LocalDate date,String course,Integer number){
        if(identity==null)return List.of();
        return db.queryForList(CUTOFF+"""
            SELECT h.race_date,h.finish,h.finish_rank,h.outcome,h.race_score,h.distance_m,h.distance_points,h.race_time
            FROM racing_app.race_start_history_v7 h CROSS JOIN cutoff c WHERE h.identity_key=? AND
            """.replace(HorseSnapshotState.HISTORY,HorseSnapshotState.history(HorseSnapshotState.ready(db)))+BEFORE+"""
            ORDER BY h.race_date,CASE WHEN h.race_number ~ '^[0-9]{1,3}$' THEN h.race_number::integer END NULLS LAST,h.unique_race
            """,date,course,number,identity);
    }
    public record JockeyHistory(java.math.BigDecimal total,long starts,long scoredRuns,long wins,long disqualifications){}
    public JockeyHistory priorJockeyHistory(String name,String region,LocalDate date,String course,Integer number){
        if(name==null||name.isBlank())return new JockeyHistory(null,0,0,0,0);
        return db.queryForObject(CUTOFF+"""
            SELECT sum(h.race_score) AS total,count(*) AS starts,count(h.race_score) AS scored_runs,
                count(*) FILTER (WHERE h.outcome='RANK' AND h.finish_rank=1) AS wins,
                count(*) FILTER (WHERE h.outcome='DQ') AS disqualifications
            FROM racing_app.race_start_history_v7 h CROSS JOIN cutoff c
            WHERE h.region=? AND h.jockey=? AND
            """.replace(HorseSnapshotState.HISTORY,HorseSnapshotState.history(HorseSnapshotState.ready(db)))+BEFORE,(rs,n)->new JockeyHistory(rs.getBigDecimal("total"),rs.getLong("starts"),rs.getLong("scored_runs"),rs.getLong("wins"),rs.getLong("disqualifications")),date,course,number,region,name.strip());
    }
    public List<Map<String,Object>> priorJockeyDistances(String name,String region,LocalDate date,String course,Integer number){
        if(name==null||name.isBlank())return List.of();
        return db.queryForList(CUTOFF+"""
            SELECT h.distance_m,sum(h.distance_points) AS distance_points
            FROM racing_app.race_start_history_v7 h CROSS JOIN cutoff c
            WHERE h.region=? AND h.jockey=? AND h.distance_m>0 AND h.distance_points IS NOT NULL AND
            """.replace(HorseSnapshotState.HISTORY,HorseSnapshotState.history(HorseSnapshotState.ready(db)))+BEFORE+" GROUP BY h.distance_m",date,course,number,region,name.strip());
    }
    static Integer distance(Object d){
        if(d==null)return null;String s=d.toString().trim().replaceAll("[mMｍＭ\\s]","");
        try{int meters=Integer.parseInt(s);return s.matches("[0-9]{1,5}")&&meters>0?meters:null;}catch(NumberFormatException e){return null;}
    }
}
