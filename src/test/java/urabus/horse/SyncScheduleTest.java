package urabus.horse;

import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SyncScheduleTest {
    @Test void midnightRollsIntoNextYearInJst(){
        var now=ZonedDateTime.parse("2026-12-31T13:15:00+09:00[Asia/Tokyo]");
        assertEquals("2027/01/01 00:00:00", SyncSchedule.displayNext(true,"0 0 0 * * *",now));
    }
    @Test void nextUsesConfiguredCronAndJapanTime(){
        var now=ZonedDateTime.parse("2026-12-30T16:00:00Z");
        assertEquals("2026/12/31 02:30:00",SyncSchedule.displayNext(true,"0 30 2 * * *",now));
    }
    @Test void disabledHasNoNextTime(){
        var now=ZonedDateTime.parse("2026-12-31T13:15:00+09:00[Asia/Tokyo]");
        assertEquals("停止中",SyncSchedule.displayNext(false,"0 0 0 * * *",now));
        assertEquals("停止中",SyncSchedule.displayNext(true,"-",now));
        assertNull(SyncSchedule.next(false,"0 0 0 * * *",now));
    }
}
