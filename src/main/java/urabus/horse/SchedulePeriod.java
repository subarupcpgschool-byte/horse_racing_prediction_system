package urabus.horse;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;

/** Inclusive calendar periods; dates are interpreted in the application's JST calendar. */
record SchedulePeriod(String view, LocalDate anchor, LocalDate start, LocalDate end,
                      LocalDate previous, LocalDate next) {
    static SchedulePeriod of(String requestedView, LocalDate anchor) {
        if ("week".equals(requestedView)) {
            LocalDate start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            return new SchedulePeriod("week", anchor, start, start.plusDays(6),
                    anchor.minusWeeks(1), anchor.plusWeeks(1));
        }
        YearMonth month = YearMonth.from(anchor);
        return new SchedulePeriod("month", anchor, month.atDay(1), month.atEndOfMonth(),
                anchor.minusMonths(1), anchor.plusMonths(1));
    }
}
