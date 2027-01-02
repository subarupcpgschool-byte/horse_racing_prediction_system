package urabus.horse;

import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AnnualScheduleServiceTest {
    private static Feed.Race race(String key,LocalDate date){
        return new Feed.Race(key,date,"テスト競馬場",1,null,null,null,null,null,"SCHEDULED",null,null,false);
    }
    @Test void yearRangeIncludesNextYear(){
        assertTrue(AnnualScheduleService.validYear(2026,2026));
        assertTrue(AnnualScheduleService.validYear(2027,2026));
        assertFalse(AnnualScheduleService.validYear(2028,2026));
        assertFalse(AnnualScheduleService.validYear(1987,2026));
    }
    @Test void multipleYearRangeOnlyIncludesPastAndCurrentYears(){
        assertTrue(AnnualScheduleService.validRange(2020,2026,2026));
        assertFalse(AnnualScheduleService.validRange(2026,2020,2026));
        assertFalse(AnnualScheduleService.validRange(2020,2027,2026));
        assertFalse(AnnualScheduleService.validRange(1987,2020,2026));
    }
    @Test void periodValidation(){
        assertTrue(AnnualScheduleService.validPeriod(6,11));
        assertTrue(AnnualScheduleService.validPeriod(6,6));
        assertFalse(AnnualScheduleService.validPeriod(11,6));
        assertFalse(AnnualScheduleService.validPeriod(0,11));
        assertFalse(AnnualScheduleService.validPeriod(6,13));
    }
    @Test void monthFilteringIncludesLeapDayAndExcludesOtherMonths(){
        var feb1=race("a",LocalDate.of(2024,2,1));
        var feb29=race("b",LocalDate.of(2024,2,29));
        var mar1=race("c",LocalDate.of(2024,3,1));
        var dec31=race("d",LocalDate.of(2023,12,31));
        assertArrayEquals(new Feed.Race[]{feb1,feb29},
            AnnualScheduleService.racesForMonth(new Feed.Race[]{feb1,feb29,mar1,dec31},YearMonth.of(2024,2)));
        assertArrayEquals(new Feed.Race[]{},AnnualScheduleService.racesForMonth(new Feed.Race[]{feb1},YearMonth.of(2024,3)));
    }
    @Test void invalidRaceDoesNotDisappearSilently(){
        assertThrows(NullPointerException.class,()->AnnualScheduleService.racesForMonth(
            new Feed.Race[]{race("invalid",null)},YearMonth.of(2026,1)));
    }
}
