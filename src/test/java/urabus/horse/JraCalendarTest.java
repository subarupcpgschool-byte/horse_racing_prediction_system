package urabus.horse;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class JraCalendarTest {
    private static byte[] zip(String ics) throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var z=new ZipOutputStream(bytes)){
            z.putNextEntry(new ZipEntry("calendar.ics"));
            z.write(ics.getBytes(StandardCharsets.UTF_8));z.closeEntry();
        }
        return bytes.toByteArray();
    }
    @Test void parsesMeetingsWithoutInventingRaceNumbers() throws Exception {
        var events=JraCalendarClient.parseZip(zip("""
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:test-1
            DTSTART;VALUE=DATE:20270105
            SUMMARY:第1回中山競馬
             第1日
            END:VEVENT
            END:VCALENDAR
            """),2027,"MEETING");
        assertEquals(1,events.size());
        assertEquals(LocalDate.of(2027,1,5),events.getFirst().date());
        assertEquals("中山",events.getFirst().course());
        assertEquals("第1回中山競馬第1日",events.getFirst().name());
    }
    @Test void gradeWithoutLocationRemainsUnknown() throws Exception {
        var events=JraCalendarClient.parseZip(zip("""
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:test-2
            DTSTART;VALUE=DATE:20271226
            SUMMARY:テスト重賞
            END:VEVENT
            END:VCALENDAR
            """),2027,"GRADE");
        assertNull(events.getFirst().course());
        assertEquals("GRADE",events.getFirst().kind());
    }
    @Test void rejectsNonCalendarAndChecksOfficialUrls() {
        assertThrows(IOException.class,()->JraCalendarClient.parseZip(new byte[]{1,2,3},2027,"GRADE"));
        assertEquals("https://www.jra.go.jp/keiba/common/calendar/jrarace2026.zip",JraCalendarClient.url(2026,"GRADE").toString());
        assertEquals("https://www.jra.go.jp/keiba/common/calendar/jrakaisai2027.zip",JraCalendarClient.url(2027,"MEETING").toString());
        assertTrue(new FeedSettingsService.Source("jra","","",false).configured());
    }
}
