package urabus.horse;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class SchedulePeriodTest {
    @Test
    void defaultMonthIncludesAllDaysAndHandlesYearBoundary() {
        var p=SchedulePeriod.of(null,LocalDate.of(2026,12,31));
        assertEquals("month",p.view());
        assertEquals(LocalDate.of(2026,12,1),p.start());
        assertEquals(LocalDate.of(2026,12,31),p.end());
        assertEquals(LocalDate.of(2026,11,30),p.previous());
        assertEquals(LocalDate.of(2027,1,31),p.next());
        assertEquals(LocalDate.of(2027,1,1),SchedulePeriod.of(p.view(),p.next()).start());
    }

    @Test
    void monthSupportsLeapAndNonLeapFebruary() {
        assertEquals(LocalDate.of(2024,2,29),SchedulePeriod.of("month",LocalDate.of(2024,2,8)).end());
        assertEquals(LocalDate.of(2026,2,28),SchedulePeriod.of("invalid",LocalDate.of(2026,2,8)).end());
    }

    @Test
    void weekRunsMondayToSundayAndRetainsAnchorOnModeSwitch() {
        var selected=LocalDate.of(2026,12,31);
        var p=SchedulePeriod.of("week",selected);
        assertEquals(LocalDate.of(2026,12,28),p.start());
        assertEquals(LocalDate.of(2027,1,3),p.end());
        assertEquals(LocalDate.of(2026,12,24),p.previous());
        assertEquals(LocalDate.of(2027,1,7),p.next());
        assertEquals(selected,p.anchor());
        assertEquals(LocalDate.of(2026,12,1),SchedulePeriod.of("month",p.anchor()).start());
    }

    @Test
    void sundayBelongsToPrecedingMonday() {
        var p=SchedulePeriod.of("week",LocalDate.of(2027,1,3));
        assertEquals(LocalDate.of(2026,12,28),p.start());
        assertEquals(LocalDate.of(2027,1,3),p.end());
        assertEquals(LocalDate.of(2027,1,4),SchedulePeriod.of("week",p.next()).start());
    }
}
