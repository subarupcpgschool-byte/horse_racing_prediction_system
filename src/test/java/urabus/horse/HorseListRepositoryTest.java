package urabus.horse;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HorseListRepositoryTest {
    @Test
    void fixedPageSizeAndWhitelistedSort() {
        assertEquals(30, HorseListRepository.PAGE_SIZE);
        assertEquals("win_rate", HorseListRepository.sortColumn("winRate"));
        assertEquals("wins", HorseListRepository.sortColumn("wins"));
        assertEquals("expectation", HorseListRepository.sortColumn("expectation"));
        assertEquals("win_rate", HorseListRepository.sortColumn("DROP TABLE"));
        assertEquals("win_rate", HorseListRepository.sortColumn(null));
    }
}
