package urabus.horse;
import org.springframework.boot.context.properties.ConfigurationProperties;
@ConfigurationProperties("racing.sync")
public record SyncSettings(boolean enabled, String mode, String baseUrl, String token, String directory,
                           String provider, int lookbackDays, boolean runOnStart) {}
