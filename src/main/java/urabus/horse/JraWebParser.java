package urabus.horse;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import java.text.Normalizer;
import org.jsoup.nodes.*;

/** All fields come from public HTML tables. Missing data remains null. */
final class JraWebParser {
    record Header(String key,LocalDate date,String course,int number,String name,String surface,Integer distance,String going,Instant start){}
    record Bundle(Header header,List<Feed.Horse> horses,List<Feed.Entry> entries,List<Feed.Result> results,List<Feed.Odds> odds){}
    private static String str(Element p,String css){Element e=p.selectFirst(css);return e==null?null:blank(e.text());}
    private static String blank(String s){return s==null||s.isBlank()?null:s.strip();}
    private static String norm(String s){return s==null?"":Normalizer.normalize(s,Normalizer.Form.NFKC).strip();}
    private static String first(String s,String regex){var m=Pattern.compile(regex).matcher(norm(s));return m.find()?m.group(1):null;}
    static Integer integer(String s){try{return Integer.valueOf(norm(s));}catch(NumberFormatException e){return null;}}
    static BigDecimal decimal(String s){try{return new BigDecimal(norm(s));}catch(NumberFormatException e){return null;}}
    private static BigDecimal oddsValue(String s){var v=decimal(s);return v!=null&&v.compareTo(BigDecimal.ONE)>=0?v:null;}
    static Header header(Document d){
        Element h=d.selectFirst(".race_header");
        if(h==null)throw new IllegalArgumentException("JRA race header absent");
        var m=Pattern.compile("(\\d{4})年\\s*(\\d{1,2})月\\s*(\\d{1,2})日.*?\\d+回(札幌|函館|福島|新潟|東京|中山|中京|京都|阪神|小倉)\\d+日").matcher(norm(str(h,".date_line .date")));
        if(!m.find())throw new IllegalArgumentException("JRA race date/course absent");
        LocalDate date=LocalDate.of(Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)));
        String course=m.group(4);
        Element image=h.selectFirst(".race_number img[alt]");
        Integer number=image==null?null:integer(first(image.attr("alt"),"(\\d+)レース"));
        if(number==null||number<1||number>12)throw new IllegalArgumentException("JRA race number absent");
        String name=str(h,".race_title .race_name");
        if(name==null)throw new IllegalArgumentException("JRA race name absent");
        String title=str(h,".race_title .cap .num");
        if(title!=null&&title.matches("第\\d+回"))name=title+name;
        String dist=norm(str(h,".type .course"));
        Integer metres=integer(first(dist.replace(",",""),"(\\d+)メートル"));
        String surface=dist.contains("障害")||dist.contains("障")?"障害":dist.contains("ダート")?"ダート":dist.contains("芝")?"芝":null;
        String going=str(h,".baba li.turf .txt, .baba li.dirt .txt");
        var time=Pattern.compile("(\\d{1,2})時(\\d{2})分").matcher(norm(str(h,".date_line .time")));
        Instant start=time.find()?date.atTime(Integer.parseInt(time.group(1)),Integer.parseInt(time.group(2))).atZone(SyncJob.JST).toInstant():null;
        return new Header("JRA:"+date+":"+course+":"+number,date,course,number,name,surface,metres,going,start);
    }
    record JockeyProfile(String name,LocalDate birth,LocalDate retiredOn){}
    static List<JockeyProfile> jockeyProfiles(Document doc,boolean retired){
        var out=new LinkedHashMap<String,JockeyProfile>();
        var pattern=Pattern.compile("^(.+?)\\s*\\("+(retired?"":"生年月日:\\s*")+"(\\d{4})年(\\d{1,2})月(\\d{1,2})日"+(retired?"引退":"")+"\\)$");
        for(Element e:doc.select("a")){
            var m=pattern.matcher(norm(e.text()));
            if(!m.matches())continue;
            String name=m.group(1).strip().replaceAll("\\s+"," ");
            LocalDate date=LocalDate.of(Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)),Integer.parseInt(m.group(4)));
            out.put(name,new JockeyProfile(name,retired?null:date,retired?date:null));
        }
        if(out.isEmpty())throw new IllegalArgumentException("JRA jockey roster format not recognized");
        return List.copyOf(out.values());
    }
    static Bundle parse(Document d,String type,Instant observed){
        Header header=header(d);
        Element table=switch(type){
            case "RESULT" -> d.selectFirst("#race_result table:has(th.place)");
            case "ODDS" -> d.selectFirst("#odds_list table.tanpuku");
            default -> d.selectFirst("table:has(th.horse):has(th.waku):has(th.num)");
        };
        if(table==null)throw new IllegalArgumentException("JRA "+type+" table absent (not published or changed)");
        var horses=new ArrayList<Feed.Horse>();var entries=new ArrayList<Feed.Entry>();
        var results=new ArrayList<Feed.Result>();var odds=new ArrayList<Feed.Odds>();
        Set<String> ids=new HashSet<>();Integer frame=null;
        for(Element row:table.select("tbody tr")){
            Element horse=row.selectFirst("td.horse a[href*='accessU.html']");
            if(horse==null){
                if(row.selectFirst("td.horse")!=null)throw new IllegalArgumentException("Horse identity not exposed");
                continue;
            }
            String id=JraWebClient.link(horse).map(l->first(l.code(),"(\\d{10})/[A-Fa-f0-9]{2}$")).orElse(null);
            if(id==null||!ids.add(id))throw new IllegalArgumentException("Missing/duplicate JRA horse identification");
            String key="JRA:"+id;
            String name=horse.text().strip();if(name.isBlank())throw new IllegalArgumentException("Horse name absent");
            String age=norm(str(row,"td.age"));
            String sex=first(age,"^(牡|牝|せん|セン)");
            Integer years=integer(first(age,"^(?:牡|牝|せん|セン)(\\d{1,2})"));
            Integer birth=years==null?null:header.date().getYear()-years;
            if(birth!=null&&(birth<1900||birth>header.date().getYear()))birth=null;
            horses.add(new Feed.Horse(key,name,sex,birth,null,null,null,null,null,null));
            Element w=row.selectFirst("td.waku img[alt]");
            if(w!=null)frame=integer(first(w.attr("alt"),"枠([1-8])"));
            Integer number=integer(str(row,"td.num"));
            if(number==null||number<1)throw new IllegalArgumentException("Horse number not yet published");
            String jockey=str(row,"td.jockey a");
            if(jockey==null)jockey=blank(norm(str(row,"td.jockey")).replaceFirst("^[▲△☆◇★]+",""));
            if(jockey!=null)jockey=norm(jockey).replaceAll("\\s+"," ");
            String trainer=str(row,"td.trainer a");if(trainer==null)trainer=str(row,"td.trainer");
            String finish=norm(str(row,"td.place"));
            String status=finish.contains("取消")||finish.contains("除外")||finish.equals("取")||finish.equals("除")?"SCRATCHED":"ENTERED";
            BigDecimal weight=decimal(str(row,"td.weight"));
            entries.add(new Feed.Entry(key,frame,number,jockey,trainer,weight,status));
            if(type.equals("RESULT")){
                if(finish.isBlank())throw new IllegalArgumentException("Race result not confirmed");
                String rank=first(finish,"^(\\d+)(?:\\s*同着)?$");
                if(rank!=null)finish=rank;
                BigDecimal body=decimal(first(str(row,"td.h_weight"),"^(\\d{3,4})"));
                results.add(new Feed.Result(header.key(),key,finish,str(row,"td.time"),body,null));
            }
            BigDecimal v=oddsValue(str(row,"td.odds_tan"));
            if(v!=null)odds.add(new Feed.Odds(header.key(),key,observed,v));
        }
        if(entries.isEmpty())throw new IllegalArgumentException("No published rows");
        return new Bundle(header,List.copyOf(horses),List.copyOf(entries),List.copyOf(results),List.copyOf(odds));
    }
}
