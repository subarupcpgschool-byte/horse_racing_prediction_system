package urabus.horse;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JockeyListRepositoryTest {
    @Test
    void fixedPageSizeAndWhitelistedSort() {
        assertEquals(30, JockeyListRepository.PAGE_SIZE);
        assertEquals("win_rate", JockeyListRepository.sortColumn("winRate"));
        assertEquals("wins", JockeyListRepository.sortColumn("wins"));
        assertEquals("expectation", JockeyListRepository.sortColumn("expectation"));
        assertEquals("win_rate", JockeyListRepository.sortColumn("DROP TABLE"));
        assertEquals("win_rate", JockeyListRepository.sortColumn(null));
    }
}
