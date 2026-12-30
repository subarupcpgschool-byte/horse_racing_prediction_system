package urabus.horse;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** Bind the project's named horse-db datasource to the actual JDBC pool. */
@Configuration(proxyBeanMethods = false)
public class HorseDataSourceConfiguration {

    @Bean("horseDataSourceProperties")
    @Primary
    @ConfigurationProperties("spring.datasource.horse-db")
    public DataSourceProperties horseDataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean("horseDataSource")
    @Primary
    @ConfigurationProperties("spring.datasource.horse-db.hikari")
    public HikariDataSource horseDataSource(
            @Qualifier("horseDataSourceProperties") DataSourceProperties properties) {
        String password = properties.getPassword();
        if (password == null || password.isBlank() || password.equals("${HORSE_DB_PASSWORD}")) {
            throw new IllegalStateException("DB password is missing. Set HORSE_DB_PASSWORD in the application environment.");
        }
        return properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    }
}
