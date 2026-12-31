package urabus.horse;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FeedSettingsServiceTest {
    @Test void normalizesBaseUrlWithoutInventingProvider(){
        assertEquals("https://bridge.example/api",FeedSettingsService.normalizeUrl(" https://bridge.example/api/ "));
        assertEquals("",FeedSettingsService.normalizeUrl(""));
    }
    @Test void rejectsCredentialsAndAmbiguousUris(){
        assertThrows(IllegalArgumentException.class,()->FeedSettingsService.normalizeUrl("file:///etc"));
        assertThrows(IllegalArgumentException.class,()->FeedSettingsService.normalizeUrl("https://user:pass@example.com"));
        assertThrows(IllegalArgumentException.class,()->FeedSettingsService.normalizeUrl("https://example.com?q=secret"));
        assertThrows(IllegalArgumentException.class,()->FeedSettingsService.normalizeUrl("https://example.com/#abc"));
    }
    @Test void emptyApiIsNotConfigured(){
        assertFalse(new FeedSettingsService.Source("http","","./feed",false).configured());
        assertTrue(new FeedSettingsService.Source("http","https://bridge.example","./feed",false).configured());
    }
}
