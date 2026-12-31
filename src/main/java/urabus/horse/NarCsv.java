package urabus.horse;

import java.io.*;
import java.nio.charset.*;
import java.time.*;
import java.time.format.*;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** NAR official 2026-05-18 CSV specification; strict ZIP/CSV parser, no HTML scraping. */
final class NarCsv {
    private NarCsv(){}
    static final DateTimeFormatter DATE=DateTimeFormatter.BASIC_ISO_DATE;
    static final long MAX_EXPANDED=300L*1024*1024;
    record Race(String key,LocalDate date,String course,int number,String name,String surface,Integer distance,String going,
                Instant start,String status,boolean fieldComplete,String payload){}
    record Horse(String key,String raceKey,String name,String sex,Integer birthYear,String birthDate,String sire,String dam,
                 Integer frame,Integer number,String jockey,String trainer,BigDecimal carried,String status,String finish,
                 String time,BigDecimal weight,String payload){}
    record Odds(String raceKey,int number,BigDecimal value){}
    record Data(List<Race> races,List<Horse> horses,Map<String,String> paybacks){}
    static Map<String,List<Map<String,String>>> zip(InputStream input,boolean odds) throws IOException {
        var files=new LinkedHashMap<String,List<Map<String,String>>>();
        long expanded=0;
        try(var zip=new ZipInputStream(input,StandardCharsets.UTF_8)) {
            for(ZipEntry en;(en=zip.getNextEntry())!=null;) {
                if(en.isDirectory())continue;
                String file=en.getName().toLowerCase(Locale.ROOT);
                if(!file.endsWith(".csv"))throw new IOException("ZIPにCSV以外のファイルがあります");
                String kind=file.endsWith("_racelist.csv")?"races":file.endsWith("_horselist.csv")?"horses":file.endsWith("_payback.csv")?"payback":file.endsWith("_odds.csv")?"odds":null;
                if(kind==null)throw new IOException("未知のCSV: "+file);
                if(odds!=kind.equals("odds"))throw new IOException("ZIP種別不一致");
                List<Map<String,String>> rows;
                if(odds){
                    // Do not hold all three large odds CSVs in memory: keep only single-win rows.
                    final long available=MAX_EXPANDED-expanded;
                    final long[] used={0};
                    InputStream limited=new FilterInputStream(zip){
                        private void count(int n)throws IOException{if(n>0&&(used[0]+=n)>available)throw new IOException("展開上限を超過");}
                        @Override public int read()throws IOException{int v=super.read();count(v<0?0:1);return v;}
                        @Override public int read(byte[] b,int off,int len)throws IOException{int n=super.read(b,off,len);count(n);return n;}
                        @Override public void close(){}
                    };
                    rows=csv(new InputStreamReader(limited,StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)),true);
                    expanded+=used[0];
                }else{
                    var out=new ByteArrayOutputStream();byte[] buf=new byte[16384];
                    for(int n;(n=zip.read(buf))!=-1;){
                        expanded+=n;if(expanded>MAX_EXPANDED)throw new IOException("展開上限を超過");out.write(buf,0,n);
                    }
                    rows=csv(decode(out.toByteArray()),false);
                }
                files.computeIfAbsent(kind,k->new ArrayList<>()).addAll(rows);
                if(files.size()>4)throw new IOException("ZIP種別異常");
            }
        }
        if(odds?!files.containsKey("odds"):!(files.containsKey("races")&&files.containsKey("horses")&&files.containsKey("payback")))
            throw new IOException("必要なCSVがありません");
        return files;
    }
    static String decode(byte[] bytes)throws IOException {
        try{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString();}
        catch(CharacterCodingException e){return Charset.forName("windows-31j").newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString();}
    }
    // RFC 4180 quoted commas, escaped quotes, embedded CR/LF; NAR uses a UTF-8 BOM.
    static List<Map<String,String>> csv(String input,boolean onlyWin)throws IOException {
        return csv(new StringReader(input),onlyWin);
    }
    static List<Map<String,String>> csv(Reader source,boolean onlyWin)throws IOException {
        var reader=new PushbackReader(new BufferedReader(source),1);
        int first=reader.read();if(first!=-1&&first!=0xfeff)reader.unread(first);
        var result=new ArrayList<Map<String,String>>();
        var row=new ArrayList<String>();var cell=new StringBuilder();boolean quoted=false;
        List<String> header=null;int winColumn=-1;
        for(;;){
            int ch=reader.read();boolean eof=ch<0;char c=eof?'\n':(char)ch;
            if(quoted){
                if(eof)throw new IOException("CSV引用符が閉じていません");
                if(c=='"'){int next=reader.read();if(next=='"')cell.append('"');else{quoted=false;if(next>=0)reader.unread(next);}}
                else cell.append(c);
                continue;
            }
            if(c=='"'&&cell.isEmpty()){quoted=true;continue;}
            if(c==','||c=='\n'||c=='\r'){
                row.add(cell.toString());cell.setLength(0);
                if(c==',')continue;
                if(c=='\r'){int next=reader.read();if(next>=0&&next!='\n')reader.unread(next);}
                if(row.size()==1&&row.getFirst().isBlank()){row.clear();if(eof)break;continue;}
                if(header==null){header=List.copyOf(row);if(new HashSet<>(header).size()!=header.size())throw new IOException("CSV列名重複");
                    if(onlyWin){winColumn=header.indexOf("賭式");if(winColumn<0)throw new IOException("賭式列がありません");}}
                else{
                    if(row.size()!=header.size())throw new IOException("CSV列数不一致");
                    if(!onlyWin||"単勝".equals(row.get(winColumn).strip())){var map=new LinkedHashMap<String,String>();for(int j=0;j<header.size();j++)map.put(header.get(j),row.get(j));result.add(map);}
                }
                row.clear();if(eof)break;
            }else cell.append(c);
        }
        if(header==null||!header.containsAll(List.of("競馬場","競走年月日","レース番号")))throw new IOException("NAR CSVヘッダー不一致");
        if(onlyWin&&!header.containsAll(List.of("賭式","番号1","オッズ")))throw new IOException("オッズCSVヘッダー不一致");
        return result;
    }
    static String v(Map<String,String> x,String k){String s=x.get(k);return s==null||s.isBlank()?null:s.strip();}
    static int requiredInt(Map<String,String> x,String k){Integer n=integer(v(x,k));if(n==null||n<=0)throw new IllegalArgumentException("必須数値: "+k);return n;}
    static Integer integer(String s){if(s==null||!s.matches("[0-9]{1,8}"))return null;return Integer.valueOf(s);}
    static BigDecimal decimal(String s){if(s==null)return null;s=s.replaceAll("^[☆△▲◇★\\s]+","");try{return new BigDecimal(s);}catch(NumberFormatException e){return null;}}
    static LocalDate date(Map<String,String>x){return LocalDate.parse(Objects.requireNonNull(v(x,"競走年月日")),DATE);}
    static String course(Map<String,String>x){return Objects.requireNonNull(v(x,"競馬場"));}
    static String key(Map<String,String>x){return date(x).format(DATE)+"_"+course(x)+"_"+requiredInt(x,"レース番号");}
    static String hash(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    static Instant start(LocalDate d,String s){try{return s==null?null:d.atTime(LocalTime.parse(String.format("%04d",Integer.parseInt(s)),DateTimeFormatter.ofPattern("HHmm"))).atZone(ZoneId.of("Asia/Tokyo")).toInstant();}catch(Exception e){return null;}}
    static String finish(Map<String,String>x){
        String rank=v(x,"着順"),diff=v(x,"着差");
        if(rank!=null&&rank.matches("[1-9][0-9]{0,2}"))return rank;
        for(String t:List.of("失格","競走中止","出走取消","競走除外","競走取止め"))if(t.equals(rank)||t.equals(diff))return t;
        return null;
    }
    static String entryStatus(String finish){if("出走取消".equals(finish)||"競走除外".equals(finish))return "SCRATCHED";if("競走取止め".equals(finish))return "CANCELLED";return "ENTERED";}
    static String time(String s){if(s==null||!s.matches("[0-9]{3,5}"))return null;int n=Integer.parseInt(s);return (n/1000)+":"+String.format("%02d",n/10%100)+"."+n%10;}
    static String quote(String s){if(s==null)return "null";return "\""+s.replace("\\","\\\\").replace("\"","\\\"").replace("\r","\\r").replace("\n","\\n").replace("\t","\\t").replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]","")+"\"";}
    static String json(Map<String,String>x){var j=new StringJoiner(",","{","}");x.forEach((k,v)->j.add(quote(k)+":"+quote(v)));return j.toString();}
    static Data races(InputStream in,YearMonth month)throws IOException{
        var files=zip(in,false);var races=new LinkedHashMap<String,Race>();var horses=new ArrayList<Horse>();var pay=new HashMap<String,String>();
        Map<String,List<Horse>> byRace=new HashMap<>();var seen=new HashSet<String>();
        var payoutRows=new LinkedHashMap<String,List<String>>();
        for(var row:files.get("payback"))if(YearMonth.from(date(row)).equals(month))payoutRows.computeIfAbsent(key(row),k->new ArrayList<>()).add(json(row));
        payoutRows.forEach((k,rows)->pay.put(k,"["+String.join(",",rows)+"]"));
        for(var x:files.get("horses")){
            LocalDate d=date(x);if(!YearMonth.from(d).equals(month))continue;
            String race=key(x),name=Objects.requireNonNull(v(x,"馬名")),birth=v(x,"生年月日"),sire=v(x,"父馬名"),dam=v(x,"母馬名");
            Integer number=requiredInt(x,"馬番"),birthYear=null;
            try{birthYear=LocalDate.parse(birth,DATE).getYear();}catch(Exception ignored){birth=null;}
            // No official ID in the CSV; an unverified/missing birth date is never merged by name alone.
            String hk=hash(birth==null?"unmatched|"+race+"|"+number:"birth|"+name+"|"+birth);
            if(!seen.add(race+"|"+hk))throw new IOException("同一レース内の馬ID重複");
            String finish=finish(x);
            var h=new Horse(hk,race,name,v(x,"性"),birthYear,birth,sire,dam,integer(v(x,"枠番")),number,
                v(x,"騎手名"),v(x,"調教師"),decimal(v(x,"負担重量")),entryStatus(finish),finish,time(v(x,"タイム")),decimal(v(x,"馬体重")),json(x));
            horses.add(h);byRace.computeIfAbsent(race,k->new ArrayList<>()).add(h);
        }
        for(var x:files.get("races")){
            LocalDate d=date(x);if(!YearMonth.from(d).equals(month))continue;
            String k=key(x),course=course(x);var entries=byRace.getOrDefault(k,List.of());
            boolean cancelled=!entries.isEmpty()&&entries.stream().allMatch(h->"CANCELLED".equals(h.status()));
            boolean completed=pay.containsKey(k)||(!entries.isEmpty()&&entries.stream().allMatch(h->h.finish()!=null)&&entries.stream().anyMatch(h->h.finish().matches("[0-9]+")));
            String surface=course.startsWith("帯広ば")?"ばんえい":v(x,"芝ダート区分");
            Integer declared=integer(v(x,"頭数"));
            boolean fieldComplete=declared!=null&&declared>0&&declared==entries.size();
            Race race=new Race(k,d,course,requiredInt(x,"レース番号"),v(x,"レース名"),surface,integer(v(x,"距離")),v(x,"馬場"),start(d,v(x,"発走時刻")),cancelled?"CANCELLED":completed?"FINAL":"SCHEDULED",fieldComplete,json(x));
            if(races.put(k,race)!=null)throw new IOException("レースキー重複");
        }
        if(!races.keySet().containsAll(byRace.keySet())||!races.keySet().containsAll(pay.keySet()))throw new IOException("出馬表・払戻金に対応するレースがありません");
        if(races.isEmpty())throw new IOException("対象月のレースが見つかりません。空月は確認が必要です");
        return new Data(List.copyOf(races.values()),List.copyOf(horses),Map.copyOf(pay));
    }
    static List<Odds> odds(InputStream in,YearMonth month)throws IOException{
        var result=new ArrayList<Odds>();
        for(var x:zip(in,true).get("odds")){
            if(!YearMonth.from(date(x)).equals(month))continue;
            var value=decimal(v(x,"オッズ"));Integer number=integer(v(x,"番号1"));
            if(value!=null&&value.compareTo(BigDecimal.ONE)>=0&&number!=null&&number>0)result.add(new Odds(key(x),number,value));
        }
        return result;
    }
}
