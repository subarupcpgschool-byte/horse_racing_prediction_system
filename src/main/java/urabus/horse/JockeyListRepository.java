package urabus.horse;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.*;

@Repository
public class JockeyListRepository {
    public static final int PAGE_SIZE = 30;
    private final JdbcTemplate db;
    JockeyListRepository(JdbcTemplate db){this.db=db;}

    public record Page(List<Map<String,Object>> rows,long total,long page,long pageCount,long first,long last) {}

    static String sortColumn(String sort) {
        return switch (sort==null?"":sort) {
            case "wins" -> "wins";
            case "expectation" -> "expectation";
            default -> "win_rate";
        };
    }

    private static final String FROM = """
        FROM (
          SELECT region,name,starts,wins,disqualifications,win_rate,expectation,total_score,scored_runs,first_race_date,last_race_date,preferred_distances
          FROM racing_app.jockey_list_stats_v7
          UNION ALL
          SELECT p.region,p.jockey_name,0::bigint,0::bigint,0::bigint,NULL::numeric,NULL::numeric,NULL::numeric,0::bigint,NULL::date,NULL::date,NULL::text
          FROM racing_app.jockey_profiles p WHERE NOT EXISTS (
              SELECT 1 FROM racing_app.jockey_list_stats_v7 s WHERE s.region=p.region AND s.name=p.jockey_name)
        ) s LEFT JOIN racing_app.jockey_profiles p
        ON p.region=s.region AND p.jockey_name=s.name
        """;
    private static final String WHERE = """
        WHERE (? OR (CASE WHEN p.retired_on IS NOT NULL AND p.retired_on<=? THEN true ELSE p.retired END) IS DISTINCT FROM true)
          AND (? OR COALESCE(p.overseas,CASE s.region WHEN 'OVERSEAS' THEN true WHEN 'DOMESTIC' THEN false WHEN 'NAR' THEN false WHEN 'BANEI' THEN false ELSE NULL::boolean END) IS DISTINCT FROM true)
          AND (?='' OR strpos(lower(s.name),lower(?))>0)
        """;

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page find(String query,boolean includeRetired,boolean includeOverseas,String sort,String direction,long requestedPage) {
        String q=query==null?"":query.strip();
        if(q.length()>100)q=q.substring(0,100);
        LocalDate today=LocalDate.now(SyncJob.JST);
        String from=FROM.replace(HorseSnapshotState.JOCKEYS,HorseSnapshotState.jockeyList(HorseSnapshotState.ready(db)));
        Long count=db.queryForObject("SELECT count(*) "+from+WHERE,Long.class,includeRetired,today,includeOverseas,q,q);
        long total=count==null?0:count;
        long pageCount=Math.max(1,(total+PAGE_SIZE-1)/PAGE_SIZE);
        long page=Math.max(1,Math.min(requestedPage,pageCount));
        long offset=(page-1)*PAGE_SIZE;
        String order=sortColumn(sort)+" "+("asc".equals(direction)?"ASC":"DESC")+" NULLS LAST,s.region ASC,s.name ASC";
        var rows=db.queryForList("""
            SELECT s.name,s.region,s.starts,s.wins,s.disqualifications,s.win_rate,s.expectation,s.total_score,s.scored_runs,
              s.first_race_date,s.last_race_date,s.preferred_distances,s.total_score/NULLIF(s.starts,0) AS race_average,p.body_weight_kg,
              CASE WHEN p.birth_date IS NOT NULL AND p.birth_date<=? THEN extract(year FROM age(CAST(? AS date),p.birth_date))::int END AS age,
              CASE WHEN p.retired_on IS NOT NULL AND p.retired_on<=? THEN true ELSE p.retired END AS retired,
              COALESCE(p.overseas,CASE s.region WHEN 'OVERSEAS' THEN true WHEN 'DOMESTIC' THEN false WHEN 'NAR' THEN false WHEN 'BANEI' THEN false ELSE NULL::boolean END) AS overseas,
              COALESCE(p.debut_date,s.first_race_date) AS career_start,
              CASE WHEN p.retired_on IS NOT NULL AND p.retired_on<=? THEN p.retired_on
                   WHEN p.retired IS FALSE THEN greatest(s.last_race_date,CAST(? AS date))
                   ELSE s.last_race_date END AS career_end,
              p.debut_date IS NOT NULL AS debut_known
            """+from+WHERE+" ORDER BY "+order+" LIMIT ? OFFSET ?",
            today,today,today,today,today,includeRetired,today,includeOverseas,q,q,PAGE_SIZE,offset);
        for(var row:rows){
            if(row.get("career_start")==null||row.get("career_end")==null){row.put("career_years",null);continue;}
            LocalDate start=LocalDate.parse(row.get("career_start").toString());
            LocalDate end=LocalDate.parse(row.get("career_end").toString());
            row.put("career_years",end.isBefore(start)?null:end.getYear()-start.getYear()+1);
        }
        return new Page(rows,total,page,pageCount,total==0?0:offset+1,offset+rows.size());
    }
    public void refresh(){HorseSnapshotState.refresh(db,HorseSnapshotState.JOCKEYS);}
}
