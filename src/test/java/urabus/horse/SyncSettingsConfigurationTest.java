package urabus.horse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.junit.jupiter.api.Assertions.*;

/** Tests configuration binding without connecting to any database or feed. */
class SyncSettingsConfigurationTest {

    @Test
    void registersAndBindsTheSyncSettingsBean() {
        new ApplicationContextRunner()
            .withUserConfiguration(SyncSettingsConfiguration.class)
            .withPropertyValues(
                "racing.sync.enabled=false",
                "racing.sync.mode=file",
                "racing.sync.base-url=https://example.invalid",
                "racing.sync.token=test-token",
                "racing.sync.directory=./test-feed",
                "racing.sync.provider=test-provider",
                "racing.sync.lookback-days=7",
                "racing.sync.run-on-start=false")
            .run(context -> {
                assertNull(context.getStartupFailure());
                assertEquals(1, context.getBeansOfType(SyncSettings.class).size());
                var settings = context.getBean(SyncSettings.class);
                assertFalse(settings.enabled());
                assertEquals("file", settings.mode());
                assertEquals("https://example.invalid", settings.baseUrl());
                assertEquals("test-token", settings.token());
                assertEquals("./test-feed", settings.directory());
                assertEquals("test-provider", settings.provider());
                assertEquals(7, settings.lookbackDays());
                assertFalse(settings.runOnStart());
            });
    }
}
