package urabus.horse;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.sql.SQLException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class HorseSnapshotStateTest {
    @Test void switchesOnlyWhenReady(){
        assertEquals("horse_list_stats_legacy_read",HorseSnapshotState.horseList(false));
        assertEquals("race_start_history_v6",HorseSnapshotState.history(false));
        assertEquals("jockey_list_stats_v6",HorseSnapshotState.jockeyList(false));
        assertEquals("horse_list_stats_v6",HorseSnapshotState.horseList(true));
        assertEquals("race_start_history_v7",HorseSnapshotState.history(true));
        assertEquals("jockey_list_stats_v7",HorseSnapshotState.jockeyList(true));
    }
    @Test void firstRefreshIsNotConcurrent(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        when(db.queryForObject(anyString(),eq(Boolean.class),eq(HorseSnapshotState.HISTORY))).thenReturn(false,true);
        HorseSnapshotState.refresh(db,HorseSnapshotState.HISTORY);
        HorseSnapshotState.refresh(db,HorseSnapshotState.HISTORY);
        verify(db).execute("REFRESH MATERIALIZED VIEW racing_app.race_start_history_v7");
        verify(db).execute("REFRESH MATERIALIZED VIEW CONCURRENTLY racing_app.race_start_history_v7");
    }
    @Test void recognizesWrappedDiskFull(){
        assertTrue(HorseSnapshotState.diskFull(new RuntimeException(new SQLException("disk full","53100"))));
        assertFalse(HorseSnapshotState.diskFull(new SQLException("other","42000")));
    }
}
