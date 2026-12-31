package urabus.horse;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FeedSettingsService {
    private final JdbcTemplate db;
    private final SyncSettings defaults;
    FeedSettingsService(JdbcTemplate db,SyncSettings defaults){this.db=db;this.defaults=defaults;}

    public record Source(String mode,String baseUrl,String directory,boolean saved) {
        public boolean configured(){
            try{
                if("jra".equals(mode))return true;
                if("http".equals(mode))return !normalizeUrl(baseUrl).isBlank();
                if("file".equals(mode))return !directory.isBlank() && Files.isRegularFile(Path.of(directory,"races.json"));
            }catch(RuntimeException ignored){}
            return false;
        }
    }
    public Source current(){
        var rows=db.query("SELECT mode,base_url,directory FROM racing_app.feed_settings WHERE provider=?",
            (rs,n)->new Source(rs.getString("mode"),rs.getString("base_url"),rs.getString("directory"),true),defaults.provider());
        return rows.isEmpty()?new Source(defaults.mode(),"jra".equals(defaults.mode())?JraCalendarClient.BASE:Objects.toString(defaults.baseUrl(),""),Objects.toString(defaults.directory(),"./feed"),false):rows.getFirst();
    }

    static String normalizeUrl(String value){
        String url=Objects.toString(value,"").strip();
        if(url.isBlank())return "";
        if(url.length()>2048)throw new IllegalArgumentException("取得元URLが長すぎます。");
        URI uri;
        try{uri=URI.create(url);}catch(IllegalArgumentException e){throw new IllegalArgumentException("正しいHTTP(S)のURLを指定してください。");}
        if(!("https".equalsIgnoreCase(uri.getScheme())||"http".equalsIgnoreCase(uri.getScheme()))
            ||uri.getHost()==null||uri.getRawUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null)
            throw new IllegalArgumentException("HTTP(S)のベースURLを指定してください。認証情報・クエリ・フラグメントはURLに含めないでください。");
        return url.replaceAll("/+$","");
    }

    @Transactional
    public boolean save(String mode,String baseUrl,String directory){
        if(!"http".equals(mode)&&!"file".equals(mode)&&!"jra".equals(mode))throw new IllegalArgumentException("取得方式を指定してください。");
        String url="http".equals(mode)?normalizeUrl(baseUrl):"jra".equals(mode)?JraCalendarClient.BASE:"";
        String dir=Objects.toString(directory,"").strip();
        if(dir.length()>1024)throw new IllegalArgumentException("フォルダーのパスが長すぎます。");
        if("http".equals(mode)&&url.isBlank())throw new IllegalArgumentException("HTTP APIのベースURLを入力してください。");
        if("file".equals(mode)){
            if(dir.isBlank())throw new IllegalArgumentException("JSONフォルダーを入力してください。");
            try{Path.of(dir);}catch(RuntimeException e){throw new IllegalArgumentException("有効なフォルダーのパスを指定してください。");}
        }
        // Prevent settings changes while a daily/manual synchronization holds the same advisory lock.
        Boolean locked=db.queryForObject("SELECT pg_try_advisory_xact_lock(?)",Boolean.class,SyncJob.LOCK_KEY);
        if(!Boolean.TRUE.equals(locked))return false;
        db.update("""
            INSERT INTO racing_app.feed_settings(provider,mode,base_url,directory) VALUES (?,?,?,?)
            ON CONFLICT(provider) DO UPDATE SET mode=excluded.mode,base_url=excluded.base_url,
            directory=excluded.directory,updated_at=now()
            """,defaults.provider(),mode,url,dir);
        return true;
    }

    @Transactional
    public boolean reset(){
        Boolean locked=db.queryForObject("SELECT pg_try_advisory_xact_lock(?)",Boolean.class,SyncJob.LOCK_KEY);
        if(!Boolean.TRUE.equals(locked))return false;
        db.update("DELETE FROM racing_app.feed_settings WHERE provider=?",defaults.provider());
        return true;
    }
}
