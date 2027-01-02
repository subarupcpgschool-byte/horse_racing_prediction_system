package urabus.horse;

import java.io.Serializable;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Destructive maintenance is available only to the authenticated settings controller. */
@Service
public class DatabaseResetService {
    private final JdbcTemplate db;
    private final String expectedDatabase;

    DatabaseResetService(JdbcTemplate db,@Value("${racing.settings.reset-database:horses_db}") String expectedDatabase){
        this.db=db;this.expectedDatabase=expectedDatabase;
    }
    public record Relation(long oid,String schema,String name,String kind) implements Serializable {
        public String qualified(){return quote(schema)+"."+quote(name);}
        public String display(){return schema+"."+name;}
        public boolean materialized(){return "m".equals(kind);}
    }
    public record Plan(String database,List<Relation> tables,List<Relation> views) implements Serializable {
        public Plan { tables=List.copyOf(tables);views=List.copyOf(views); }
    }
    public enum Status { RESET, BUSY, CHANGED, WRONG_DATABASE, EMPTY }
    public record Result(Status status,int tables,int views) {}
    static String quote(String ident){return "\""+ident.replace("\"","\"\"")+"\"";}
    // No parameter from the browser is used as an SQL identifier. Catalog names are quoted.
    static final String RELATIONS_SQL="""
        SELECT c.oid::bigint AS oid,n.nspname AS schema_name,c.relname AS object_name,c.relkind::text AS kind
        FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
        WHERE c.relkind IN ('r','p','m') AND NOT c.relispartition
          AND left(n.nspname,3)<>'pg_' AND n.nspname<>'information_schema'
          AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_depend d
            WHERE d.classid='pg_catalog.pg_class'::regclass AND d.objid=c.oid AND d.deptype='e')
        ORDER BY n.nspname,c.relname,c.oid
        """;
    // Only actual app versions need to be populated. Old/other materialized views
    // are explicitly cleared (WITH NO DATA) and can be refreshed by their owners.
    static final List<String> CURRENT_VIEWS=List.of(
        "horse_list_stats_v5","horse_origin_stats","jockey_list_stats_v6","race_start_history_v6",
        HorseSnapshotState.HISTORY,HorseSnapshotState.HORSES,HorseSnapshotState.JOCKEYS
    );
    String database(){return db.queryForObject("SELECT current_database()",String.class);}
    boolean allowed(String database){return expectedDatabase!=null&&!expectedDatabase.isBlank()&&expectedDatabase.equals(database);}
    @Transactional(readOnly=true)
    public Plan preview(){
        String database=database();
        if(!allowed(database))return new Plan(database,List.of(),List.of());
        var relations=db.query(RELATIONS_SQL,(rs,n)->new Relation(rs.getLong("oid"),rs.getString("schema_name"),
            rs.getString("object_name"),rs.getString("kind")));
        return new Plan(database,relations.stream().filter(r->!r.materialized()).toList(),
            relations.stream().filter(Relation::materialized).toList());
    }

    @Transactional
    public Result reset(Plan confirmed){
        // Serialize with every scheduled/manual sync, annual import, NAR import and identity refresh.
        if(!allowed(database()))return new Result(Status.WRONG_DATABASE,0,0);
        if(!Boolean.TRUE.equals(db.queryForObject("SELECT pg_try_advisory_xact_lock(?)",Boolean.class,SyncJob.LOCK_KEY)))
            return new Result(Status.BUSY,0,0);
        db.execute("SET LOCAL lock_timeout = '5s'");
        db.execute("SET LOCAL statement_timeout = '120s'");
        Plan fresh=preview();
        if(!fresh.equals(confirmed))return new Result(Status.CHANGED,0,0);
        if(fresh.tables().isEmpty()&&fresh.views().isEmpty())return new Result(Status.EMPTY,0,0);

        if(!fresh.tables().isEmpty()){
            // Single atomic TRUNCATE with all FK peers; RESTRICT never follows unlisted dependencies.
            String targets=fresh.tables().stream().map(r->("p".equals(r.kind())?"":"ONLY ")+r.qualified()).collect(Collectors.joining(", "));
            db.execute("TRUNCATE TABLE "+targets+" RESTART IDENTITY RESTRICT");
        }
        // Clear ALL old snapshots too: they otherwise retain rows after TRUNCATE.
        for(Relation view:fresh.views())db.execute("REFRESH MATERIALIZED VIEW "+view.qualified()+" WITH NO DATA");
        // Keep the app readable with empty, populated snapshots, in dependency order.
        // Obsolete/custom snapshots remain cleared, not rebuilt from other sources.
        for(String name:CURRENT_VIEWS){
            fresh.views().stream().filter(r->r.schema().equals("racing_app")&&r.name().equals(name))
                .findFirst().ifPresent(r->db.execute("REFRESH MATERIALIZED VIEW "+r.qualified()));
        }
        return new Result(Status.RESET,fresh.tables().size(),fresh.views().size());
    }
}
