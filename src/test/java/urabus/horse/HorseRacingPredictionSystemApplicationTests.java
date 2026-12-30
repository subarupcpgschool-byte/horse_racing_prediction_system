package urabus.horse;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.ApplicationContext;
import static org.junit.jupiter.api.Assertions.*;

/** Context and configuration smoke test; deliberately never contacts the supplied remote DB. */
@SpringBootTest(classes=HorseRacingPredictionSystemApplication.class, properties={
    "spring.datasource.horse-db.url=jdbc:postgresql://127.0.0.1:1/horse_test",
    "spring.datasource.horse-db.username=test",
    "spring.datasource.horse-db.password=test",
    "spring.sql.init.mode=never",
    "racing.sync.enabled=false",
    "racing.sync.run-on-start=false",
    "racing.sync.mode=file",
    "racing.sync.provider=context-test",
    "racing.sync.lookback-days=3"
})
class HorseRacingPredictionSystemApplicationTests {
    @Autowired HikariDataSource dataSource;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired SyncSettings syncSettings;
    @Autowired ApplicationContext context;

    @Test
    void syncSettingsIsRegisteredAndBoundExactlyOnce() {
        assertEquals(1, context.getBeansOfType(SyncSettings.class).size());
        assertFalse(syncSettings.enabled());
        assertFalse(syncSettings.runOnStart());
        assertEquals("file", syncSettings.mode());
        assertEquals("context-test", syncSettings.provider());
        assertEquals(3, syncSettings.lookbackDays());
        assertNotNull(context.getBean(FeedClient.class));
    }

    @Test
    void contextLoadsAndBindsHorseDatasource() {
        assertEquals("jdbc:postgresql://127.0.0.1:1/horse_test", dataSource.getJdbcUrl());
        assertEquals("test", dataSource.getUsername());
        assertEquals("SET TIME ZONE 'Asia/Tokyo'", dataSource.getConnectionInitSql());
        assertSame(dataSource, jdbcTemplate.getDataSource());
    }
}
