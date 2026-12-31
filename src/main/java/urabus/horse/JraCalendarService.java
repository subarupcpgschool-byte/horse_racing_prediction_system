package urabus.horse;

import java.util.ArrayList;
import org.springframework.stereotype.Service;

@Service
class JraCalendarService {
    private final JraCalendarClient client;
    private final JraCalendarRepository repo;
    JraCalendarService(JraCalendarClient client,JraCalendarRepository repo){this.client=client;this.repo=repo;}
    int importYear(int year) throws Exception {
        // Both downloads must succeed before any existing calendar is replaced.
        var events=new ArrayList<>(client.fetch(year,"MEETING"));
        events.addAll(client.fetch(year,"GRADE"));
        return repo.replace(year,events);
    }
}
