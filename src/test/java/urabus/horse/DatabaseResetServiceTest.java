package urabus.horse;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseResetServiceTest {
    private final JdbcTemplate db=mock(JdbcTemplate.class);
    private final DatabaseResetService service=spy(new DatabaseResetService(db,"horses_db"));
    private final DatabaseResetService.Relation horses=new DatabaseResetService.Relation(1,"horse_racing","horses","r");
    private final DatabaseResetService.Relation runs=new DatabaseResetService.Relation(2,"racing_app","sync_runs","r");
    private final DatabaseResetService.Relation history=new DatabaseResetService.Relation(3,"racing_app","race_start_history_v7","m");
    private final DatabaseResetService.Relation stats=new DatabaseResetService.Relation(4,"racing_app","horse_list_stats_v6","m");
    private final DatabaseResetService.Relation obsolete=new DatabaseResetService.Relation(5,"racing_app","old_view","m");
    private final DatabaseResetService.Plan plan=new DatabaseResetService.Plan("horses_db",List.of(horses,runs),List.of(stats,history,obsolete));

    @Test void resetAllInSingleRestrictTruncateAndClearsSnapshots(){
        when(db.queryForObject("SELECT current_database()",String.class)).thenReturn("horses_db");
        when(db.queryForObject("SELECT pg_try_advisory_xact_lock(?)",Boolean.class,SyncJob.LOCK_KEY)).thenReturn(true);
        doReturn(plan).when(service).preview();
        assertEquals(new DatabaseResetService.Result(DatabaseResetService.Status.RESET,2,3),service.reset(plan));
        var order=inOrder(db);
        order.verify(db).execute("TRUNCATE TABLE ONLY \"horse_racing\".\"horses\", ONLY \"racing_app\".\"sync_runs\" RESTART IDENTITY RESTRICT");
        order.verify(db).execute("REFRESH MATERIALIZED VIEW \"racing_app\".\"horse_list_stats_v6\" WITH NO DATA");
        order.verify(db).execute("REFRESH MATERIALIZED VIEW \"racing_app\".\"race_start_history_v7\" WITH NO DATA");
        order.verify(db).execute("REFRESH MATERIALIZED VIEW \"racing_app\".\"old_view\" WITH NO DATA");
        order.verify(db).execute("REFRESH MATERIALIZED VIEW \"racing_app\".\"race_start_history_v7\"");
        order.verify(db).execute("REFRESH MATERIALIZED VIEW \"racing_app\".\"horse_list_stats_v6\"");
    }
    @Test void refusesWrongDatabase(){
        when(db.queryForObject("SELECT current_database()",String.class)).thenReturn("other");
        assertEquals(DatabaseResetService.Status.WRONG_DATABASE,service.reset(plan).status());
        verify(db,never()).execute(anyString());
    }
    @Test void refusesSyncLockConflict(){
        when(db.queryForObject("SELECT current_database()",String.class)).thenReturn("horses_db");
        when(db.queryForObject("SELECT pg_try_advisory_xact_lock(?)",Boolean.class,SyncJob.LOCK_KEY)).thenReturn(false);
        assertEquals(DatabaseResetService.Status.BUSY,service.reset(plan).status());
        verify(db,never()).execute(anyString());
    }
    @Test void refusesChangedScope(){
        when(db.queryForObject("SELECT current_database()",String.class)).thenReturn("horses_db");
        when(db.queryForObject("SELECT pg_try_advisory_xact_lock(?)",Boolean.class,SyncJob.LOCK_KEY)).thenReturn(true);
        doReturn(new DatabaseResetService.Plan("horses_db",List.of(runs),List.of())).when(service).preview();
        assertEquals(DatabaseResetService.Status.CHANGED,service.reset(plan).status());
        verify(db,never()).execute(startsWith("TRUNCATE"));
    }
    @Test void safelyQuotesIdentifiers(){
        assertEquals("\"strange\"\"name\"",DatabaseResetService.quote("strange\"name"));
        assertEquals("\"a.b\".\"t\"\"x\"",new DatabaseResetService.Relation(9,"a.b","t\"x","r").qualified());
    }
}
