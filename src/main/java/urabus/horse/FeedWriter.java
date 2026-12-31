package urabus.horse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Timestamp;
import java.time.*;
import java.util.Objects;
@Service
public class FeedWriter {
    private final JdbcTemplate db;
    private final SyncSettings cfg;
    FeedWriter(JdbcTemplate db,SyncSettings cfg){this.db=db;this.cfg=cfg;}
    private String p(){return cfg.provider();}
    private static String required(String s){if(s==null||s.isBlank())throw new IllegalArgumentException("必須文字列が空");return s;}
    private static Timestamp ts(Instant i){return i==null?null:Timestamp.from(i);}
    @Transactional
    public int horses(Feed.Horse[] rows){
        for(var h:rows) db.update("""
          INSERT INTO racing_app.horses(provider,horse_key,name,sex,birth_year,registered_on,sire_name,dam_name,legacy_horse_id,retired,overseas)
          VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(provider,horse_key) DO UPDATE SET
          name=excluded.name,sex=COALESCE(excluded.sex,horses.sex),birth_year=COALESCE(excluded.birth_year,horses.birth_year),
          registered_on=COALESCE(excluded.registered_on,horses.registered_on),sire_name=COALESCE(excluded.sire_name,horses.sire_name),
          dam_name=COALESCE(excluded.dam_name,horses.dam_name),legacy_horse_id=COALESCE(excluded.legacy_horse_id,horses.legacy_horse_id),retired=COALESCE(excluded.retired,horses.retired),overseas=COALESCE(excluded.overseas,horses.overseas),updated_at=now()
          """,p(),required(h.horseKey()),required(h.name()),h.sex(),h.birthYear(),h.registeredOn(),h.sireName(),h.damName(),h.legacyHorseId(),h.retired(),h.overseas());
        return rows.length;
    }
    @Transactional
    public int races(Feed.Race[] rows, LocalDate from, LocalDate through){
        int count=0;
        for(var r:rows){
            Objects.requireNonNull(r.raceDate());
            if(r.raceDate().isBefore(from)||r.raceDate().isAfter(through))continue;
            db.update("""
              INSERT INTO racing_app.races(provider,race_key,race_date,racecourse,race_number,race_name,surface,distance_m,going,start_at,status,overseas)
              VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(provider,race_key) DO UPDATE SET
              race_date=excluded.race_date,racecourse=excluded.racecourse,race_number=excluded.race_number,race_name=COALESCE(CASE WHEN btrim(excluded.race_name) NOT IN ('','名称未登録','未登録') THEN btrim(excluded.race_name) END,races.race_name),
              surface=COALESCE(excluded.surface,races.surface),distance_m=COALESCE(excluded.distance_m,races.distance_m),going=COALESCE(excluded.going,races.going),start_at=COALESCE(excluded.start_at,races.start_at),
              status=CASE WHEN races.status IN ('FINAL','CANCELLED') AND excluded.status='SCHEDULED' THEN races.status ELSE excluded.status END,overseas=COALESCE(excluded.overseas,races.overseas),updated_at=now()
              """,p(),required(r.raceKey()),r.raceDate(),required(r.racecourse()),r.raceNumber(),r.raceName(),r.surface(),r.distanceM(),r.going(),ts(r.startAt()),r.status()==null?"SCHEDULED":r.status(),r.overseas());
            if(r.entries()!=null) for(var e:r.entries()){
                db.update("""
                  INSERT INTO racing_app.entries(provider,race_key,horse_key,frame_number,horse_number,jockey,trainer,carried_weight,status)
                  VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT(provider,race_key,horse_key) DO UPDATE SET
                  frame_number=COALESCE(excluded.frame_number,entries.frame_number),horse_number=COALESCE(excluded.horse_number,entries.horse_number),jockey=COALESCE(excluded.jockey,entries.jockey),trainer=COALESCE(excluded.trainer,entries.trainer),
                  carried_weight=COALESCE(excluded.carried_weight,entries.carried_weight),status=CASE WHEN entries.status IN ('SCRATCHED','CANCELLED') AND excluded.status='ENTERED' THEN entries.status ELSE excluded.status END,updated_at=now()
                  """,p(),r.raceKey(),required(e.horseKey()),e.frameNumber(),e.horseNumber(),e.jockey(),e.trainer(),e.carriedWeight(),e.status()==null?"ENTERED":e.status());
            }
            if(r.odds()!=null) for(var o:r.odds()){
                if(!r.raceKey().equals(o.raceKey()))throw new IllegalArgumentException("オッズのレースID不一致");
                saveOdds(o);
            }
            count++;
        }
        return count;
    }
    @Transactional
    public int results(Feed.Result[] rows,LocalDate from,LocalDate through){
        int count=0;
        for(var r:rows){
            var dates=db.queryForList("SELECT race_date FROM racing_app.races WHERE provider=? AND race_key=?",java.sql.Date.class,p(),required(r.raceKey()));
            if(dates.isEmpty())throw new IllegalArgumentException("レース未登録");
            var date=dates.getFirst().toLocalDate();
            if(date.isBefore(from)||date.isAfter(through))continue;
            count+=db.update("""
              INSERT INTO racing_app.results(provider,race_key,horse_key,finish_raw,race_time,body_weight,final_odds)
              SELECT ?,?,?,?,?,?,? WHERE EXISTS (SELECT 1 FROM racing_app.races WHERE provider=? AND race_key=? AND race_date BETWEEN ? AND ?)
              ON CONFLICT(provider,race_key,horse_key) DO UPDATE SET finish_raw=excluded.finish_raw,race_time=excluded.race_time,
              body_weight=COALESCE(excluded.body_weight,results.body_weight),final_odds=COALESCE(excluded.final_odds,results.final_odds),updated_at=now()
              """,p(),required(r.raceKey()),required(r.horseKey()),required(r.finishRaw()),r.raceTime(),r.bodyWeight(),r.finalOdds(),p(),r.raceKey(),from,through);
        }
        return count;
    }
    @Transactional
    public int odds(Feed.Odds[] rows,LocalDate date){
        int count=0;
        for(var o:rows){
            var dates=db.queryForList("SELECT race_date FROM racing_app.races WHERE provider=? AND race_key=?",java.sql.Date.class,p(),required(o.raceKey()));
            if(dates.isEmpty())throw new IllegalArgumentException("レース未登録");
            if(dates.getFirst().toLocalDate().equals(date)) count+=saveOdds(o);
        }
        return count;
    }
    private int saveOdds(Feed.Odds o){
        Objects.requireNonNull(o.observedAt());Objects.requireNonNull(o.winOdds());
        if(o.observedAt().isAfter(Instant.now().plusSeconds(300)))throw new IllegalArgumentException("未来のオッズ観測時刻");
        return db.update("""
          INSERT INTO racing_app.odds(provider,race_key,horse_key,observed_at,win_odds)
          VALUES (?,?,?,?,?) ON CONFLICT(provider,race_key,horse_key,observed_at) DO UPDATE SET win_odds=excluded.win_odds
          """,p(),required(o.raceKey()),required(o.horseKey()),ts(o.observedAt()),o.winOdds());
    }
}
