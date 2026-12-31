package urabus.horse;
import java.nio.file.*;
import java.time.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@Component
public class FeedClient {
    private final SyncSettings cfg;
    private final FeedSettingsService settings;
    private final RestClient http;
    private final JsonMapper json=JsonMapper.builder().build();
    FeedClient(SyncSettings cfg,RestClient.Builder builder,FeedSettingsService settings) {
        this.cfg=cfg;this.settings=settings;
        var factory=new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(60000);
        this.http=builder.requestFactory(factory).build();
    }
    public <T> T fetch(String kind, LocalDate from, LocalDate through, Class<T> type) throws Exception {
        T value;
        var source=settings.current();
        if(!source.configured())throw new IllegalStateException("取得元未設定");
        if("file".equals(source.mode())) {
            var path=Path.of(source.directory(),kind+".json");
            value=json.readValue(Files.readAllBytes(path),type);
        } else if("http".equals(source.mode())) {
            var request=http.get().uri(java.net.URI.create(FeedSettingsService.normalizeUrl(source.baseUrl())+"/"+kind+"?from="+from+"&through="+through));
            if(cfg.token()!=null && !cfg.token().isBlank()) request.headers(h->h.setBearerAuth(cfg.token()));
            value=request.retrieve().body(type);
        } else throw new IllegalArgumentException("JRAカレンダーはJraCalendarServiceで取得します。JSONの取得にはhttpまたはfileを指定してください。");
        if(value==null) throw new IllegalStateException("データ取得結果が空の応答です");
        return value;
    }
}
