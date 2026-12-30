package urabus.horse;
import java.nio.file.*;
import java.time.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Component
public class FeedClient {
    private final SyncSettings cfg;
    private final RestClient http;
    private final JsonMapper json=JsonMapper.builder().build();
    FeedClient(SyncSettings cfg,RestClient.Builder builder) {
        this.cfg=cfg;
        var factory=new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(60000);
        this.http=builder.requestFactory(factory).build();
    }
    public <T> T fetch(String kind, LocalDate from, LocalDate through, Class<T> type) throws Exception {
        T value;
        if("file".equals(cfg.mode())) {
            var path=Path.of(cfg.directory(),kind+".json");
            value=json.readValue(Files.readAllBytes(path),type);
        } else if("http".equals(cfg.mode())) {
            if(cfg.baseUrl()==null || cfg.baseUrl().isBlank()) throw new IllegalStateException("FEED_BASE_URL 未設定");
            var request=http.get().uri(cfg.baseUrl().replaceAll("/+$","")+"/"+kind+"?from="+from+"&through="+through);
            if(cfg.token()!=null && !cfg.token().isBlank()) request.headers(h->h.setBearerAuth(cfg.token()));
            value=request.retrieve().body(type);
        } else throw new IllegalArgumentException("FEED_MODE は http または file");
        if(value==null) throw new IllegalStateException("データ取得結果が空の応答です");
        return value;
    }
}
