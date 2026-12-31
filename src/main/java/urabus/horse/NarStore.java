package urabus.horse;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Monthly data transaction; fixed source namespace keeps JRA and NAR keys independent. */
@Service
public class NarStore {
    private final JdbcTemplate db;
    NarStore(JdbcTemplate db){this.db=db;}
    static final String PROVIDER="nar";
    @Transactional
    public int save(NarCsv.Data data,YearMonth month) {
        var unique=new LinkedHashMap<String,NarCsv.Horse>();
        for(var h:data.horses())unique.put(h.key(),h);
        var horses=unique.values();
        db.batchUpdate("""
            INSERT INTO racing_app.horses(provider,horse_key,name,sex,birth_year,sire_name,dam_name,overseas)
            VALUES ('nar',?,?,?,?,?,?,false)
            ON CONFLICT(provider,horse_key) DO UPDATE SET name=excluded.name,sex=COALESCE(excluded.sex,horses.sex),
              birth_year=COALESCE(excluded.birth_year,horses.birth_year),sire_name=COALESCE(excluded.sire_name,horses.sire_name),
              dam_name=COALESCE(excluded.dam_name,horses.dam_name),updated_at=now()
            """,horses,500,(ps,h)->{ps.setString(1,h.key());ps.setString(2,h.name());ps.setString(3,h.sex());ps.setObject(4,h.birthYear());ps.setString(5,h.sire());ps.setString(6,h.dam());});
        db.batchUpdate("""
            INSERT INTO racing_app.races(provider,race_key,race_date,racecourse,race_number,race_name,surface,distance_m,going,start_at,status,overseas,nar_field_complete)
            VALUES ('nar',?,?,?,?,?,?,?,?,?,?,false,?)
            ON CONFLICT(provider,race_key) DO UPDATE SET race_name=COALESCE(excluded.race_name,races.race_name),surface=COALESCE(excluded.surface,races.surface),
            distance_m=COALESCE(excluded.distance_m,races.distance_m),going=COALESCE(excluded.going,races.going),start_at=COALESCE(excluded.start_at,races.start_at),
            status=CASE WHEN races.status IN ('FINAL','CANCELLED') AND excluded.status='SCHEDULED' THEN races.status ELSE excluded.status END,nar_field_complete=excluded.nar_field_complete,updated_at=now()
            """,data.races(),500,(ps,r)->{ps.setString(1,r.key());ps.setObject(2,r.date());ps.setString(3,r.course());ps.setInt(4,r.number());ps.setString(5,r.name());ps.setString(6,r.surface());ps.setObject(7,r.distance());ps.setString(8,r.going());ps.setTimestamp(9,r.start()==null?null:Timestamp.from(r.start()));ps.setString(10,r.status());ps.setBoolean(11,r.fieldComplete());});
        db.batchUpdate("""
            INSERT INTO racing_app.entries(provider,race_key,horse_key,frame_number,horse_number,jockey,trainer,carried_weight,status)
            VALUES ('nar',?,?,?,?,?,?,?,?)
            ON CONFLICT(provider,race_key,horse_key) DO UPDATE SET frame_number=COALESCE(excluded.frame_number,entries.frame_number),
              horse_number=COALESCE(excluded.horse_number,entries.horse_number),jockey=COALESCE(excluded.jockey,entries.jockey),
              trainer=COALESCE(excluded.trainer,entries.trainer),carried_weight=COALESCE(excluded.carried_weight,entries.carried_weight),status=excluded.status,updated_at=now()
            """,data.horses(),500,(ps,h)->{ps.setString(1,h.raceKey());ps.setString(2,h.key());ps.setObject(3,h.frame());ps.setObject(4,h.number());ps.setString(5,h.jockey());ps.setString(6,h.trainer());ps.setBigDecimal(7,h.carried());ps.setString(8,h.status());});
        var finished=data.horses().stream().filter(h->h.finish()!=null&&!"CANCELLED".equals(h.status())).toList();
        db.batchUpdate("""
            INSERT INTO racing_app.results(provider,race_key,horse_key,finish_raw,race_time,body_weight)
            VALUES ('nar',?,?,?,?,?)
            ON CONFLICT(provider,race_key,horse_key) DO UPDATE SET finish_raw=excluded.finish_raw,race_time=COALESCE(excluded.race_time,results.race_time),
              body_weight=COALESCE(excluded.body_weight,results.body_weight),updated_at=now()
            """,finished,500,(ps,h)->{ps.setString(1,h.raceKey());ps.setString(2,h.key());ps.setString(3,h.finish());ps.setString(4,h.time());ps.setBigDecimal(5,h.weight());});
        db.batchUpdate("""
            INSERT INTO racing_app.nar_race_extra(race_key,race_data,payback_data) VALUES (?,CAST(? AS jsonb),CAST(? AS jsonb))
            ON CONFLICT(race_key) DO UPDATE SET race_data=excluded.race_data,payback_data=COALESCE(excluded.payback_data,nar_race_extra.payback_data)
            """,data.races(),500,(ps,r)->{ps.setString(1,r.key());ps.setString(2,r.payload());ps.setString(3,data.paybacks().get(r.key()));});
        db.batchUpdate("""
            INSERT INTO racing_app.nar_entry_extra(race_key,horse_key,source_data) VALUES (?,?,CAST(? AS jsonb))
            ON CONFLICT(race_key,horse_key) DO UPDATE SET source_data=excluded.source_data
            """,data.horses(),500,(ps,h)->{ps.setString(1,h.raceKey());ps.setString(2,h.key());ps.setString(3,h.payload());});
        mark(month,"RACE","COMPLETE",data.races().size(),"レース・出馬表・成績・払戻情報");
        return data.races().size();
    }
    /** Monthly odds file contains final odds. Upsert final odds directly, no invented observation times. */
    @Transactional
    public int saveOdds(List<NarCsv.Odds> odds,YearMonth month){
        if(odds.isEmpty())throw new IllegalArgumentException("対象月の単勝オッズがありません");
        db.batchUpdate("""
            INSERT INTO racing_app.nar_win_odds(race_key,horse_number,win_odds) VALUES (?,?,?)
            ON CONFLICT(race_key,horse_number) DO UPDATE SET win_odds=excluded.win_odds
            """,odds,500,(ps,o)->{ps.setString(1,o.raceKey());ps.setInt(2,o.number());ps.setBigDecimal(3,o.value());});
        var counts=db.batchUpdate("""
            UPDATE racing_app.results r SET final_odds=?,updated_at=now()
            FROM racing_app.entries e
            WHERE r.provider='nar' AND e.provider=r.provider AND e.race_key=r.race_key AND e.horse_key=r.horse_key
              AND e.race_key=? AND e.horse_number=?
            """,odds,500,(ps,o)->{ps.setBigDecimal(1,o.value());ps.setString(2,o.raceKey());ps.setInt(3,o.number());});
        int actual=0;for(int[] group:counts)for(int n:group)actual+=n>=0?n:1;
        mark(month,"ODDS","COMPLETE",odds.size(),"単勝確定オッズ・結果との対応 "+actual+" 件");
        return odds.size();
    }
    void mark(YearMonth month,String kind,String status,int count,String message){
        db.update("""
            INSERT INTO racing_app.nar_import_month(month_start,kind,status,records,message) VALUES (?,?,?,?,?)
            ON CONFLICT(month_start,kind) DO UPDATE SET status=excluded.status,records=excluded.records,message=excluded.message,updated_at=now()
            """,month.atDay(1),kind,status,count,message);
    }
    boolean complete(YearMonth month,String kind){
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM racing_app.nar_import_month WHERE month_start=? AND kind=? AND status='COMPLETE')
            """,Boolean.class,month.atDay(1),kind));
    }
    List<Map<String,Object>> progress(){return db.queryForList("SELECT month_start,kind,status,records,updated_at,message FROM racing_app.nar_import_month ORDER BY month_start DESC,kind");}
    Map<String,Object> totals(){return db.queryForMap("""
        SELECT count(*) AS races,count(*) FILTER(WHERE status='FINAL') AS finals,min(race_date) AS first_date,max(race_date) AS last_date
        FROM racing_app.races WHERE provider='nar'
        """);}
}
