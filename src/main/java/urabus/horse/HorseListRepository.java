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

    private static final String FROM = """
        FROM racing_app.horse_list_stats_v5 s
        LEFT JOIN racing_app.horse_origin_stats o USING(identity_key)
        """;
    private static final String WHERE = """
        WHERE (? OR retired IS DISTINCT FROM true)
          AND (? OR o.overseas IS DISTINCT FROM true)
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
        Long count=db.queryForObject("SELECT count(*) "+FROM+WHERE,
            Long.class,includeRetired,includeOverseas,q,q);
        long total=count==null?0:count;
        long pageCount=Math.max(1,(total+PAGE_SIZE-1)/PAGE_SIZE);
        long page=Math.max(1,Math.min(requestedPage,pageCount));
        long offset=(page-1)*PAGE_SIZE;
        String order=sortColumn(sort)+" "+("asc".equals(direction)?"ASC":"DESC")+" NULLS LAST, identity_key ASC";
        int currentYear=LocalDate.now(SyncJob.JST).getYear();
        var rows=db.queryForList("""
            SELECT identity_key,name,retired,o.overseas,starts,wins,win_rate,
                   CASE WHEN birth_year IS NOT NULL AND birth_year BETWEEN 1800 AND ? THEN ?-birth_year END AS age,
                   body_weight,body_weight_date,jockeys,expectation,total_score,scored_runs,race_average,age_points,preferred_distances,
                   CASE WHEN identity_key LIKE 'F:["nar",%' THEN 'NAR' ELSE 'OTHER' END AS competition
            """+FROM+WHERE+" ORDER BY "+order+" LIMIT ? OFFSET ?",
            currentYear,currentYear,
            includeRetired,includeOverseas,q,q,PAGE_SIZE,offset);
        return new Page(rows,total,page,pageCount,total==0?0:offset+1,offset+rows.size());
    }

    public void refresh() {
        db.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY racing_app.horse_list_stats_v5");
        db.execute("REFRESH MATERIALIZED VIEW CONCURRENTLY racing_app.horse_origin_stats");
    }
}
