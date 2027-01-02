package urabus.horse;

import org.springframework.jdbc.core.JdbcTemplate;

/** Read views are switched only after all three new snapshots have been published. */
final class HorseSnapshotState {
    private HorseSnapshotState(){}
    static final String HISTORY="race_start_history_v7";
    static final String HORSES="horse_list_stats_v6";
    static final String JOCKEYS="jockey_list_stats_v7";
    static boolean ready(JdbcTemplate db){
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT count(*)=3 AND COALESCE(bool_and(ispopulated),false)
            FROM pg_catalog.pg_matviews WHERE schemaname='racing_app'
              AND matviewname IN ('race_start_history_v7','horse_list_stats_v6','jockey_list_stats_v7')
            """,Boolean.class));
    }
    static String horseList(boolean ready){return ready?HORSES:"horse_list_stats_legacy_read";}
    static String history(boolean ready){return ready?HISTORY:"race_start_history_v6";}
    static String jockeyList(boolean ready){return ready?JOCKEYS:"jockey_list_stats_v6";}
    static void refresh(JdbcTemplate db,String view){
        // CONCURRENTLY is forbidden until the initial population has succeeded.
        if(!java.util.Set.of(HISTORY,HORSES,JOCKEYS).contains(view))throw new IllegalArgumentException("unexpected snapshot");
        boolean populated=Boolean.TRUE.equals(db.queryForObject("""
            SELECT ispopulated FROM pg_catalog.pg_matviews WHERE schemaname='racing_app' AND matviewname=?
            """,Boolean.class,view));
        db.execute("REFRESH MATERIALIZED VIEW "+(populated?"CONCURRENTLY ":"")+"racing_app."+view);
    }
    static boolean diskFull(Throwable error){
        for(Throwable t=error;t!=null;t=t.getCause()){
            if(t instanceof java.sql.SQLException sql && "53100".equals(sql.getSQLState()))return true;
            if(t.getCause()==t)break;
        }
        return false;
    }
}
