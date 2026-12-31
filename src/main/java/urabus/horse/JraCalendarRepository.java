package urabus.horse;

import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JraCalendarRepository {
    private final JdbcTemplate db;
    JraCalendarRepository(JdbcTemplate db){this.db=db;}
    @Transactional
    public int replace(int year,List<JraCalendarParser.Event> events){
        db.update("DELETE FROM racing_app.jra_calendar_events WHERE calendar_year=?",year);
        db.batchUpdate("""
            INSERT INTO racing_app.jra_calendar_events
            (calendar_year,event_key,event_date,event_type,racecourse,event_name,source_url)
            VALUES (?,?,?,?,?,?,?)
            """,events,100,(ps,e)->{
            ps.setInt(1,year);ps.setString(2,e.key());ps.setObject(3,e.date());
            ps.setString(4,e.kind());ps.setString(5,e.course());ps.setString(6,e.name());
            ps.setString(7,JraCalendarClient.url(year,e.kind()).toString());
        });
        return events.size();
    }
    public List<Map<String,Object>> find(LocalDate from,LocalDate through){
        return db.queryForList("""
            SELECT event_date,event_type,racecourse,event_name,source_url
            FROM racing_app.jra_calendar_events WHERE event_date BETWEEN ? AND ?
            ORDER BY event_date,event_type DESC,racecourse NULLS LAST,event_name
            """,from,through);
    }
}
