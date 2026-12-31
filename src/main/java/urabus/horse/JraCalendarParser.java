package urabus.horse;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.text.Normalizer;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Parses RFC 5545 calendar events, not race entries or results. */
final class JraCalendarParser {
    static final List<String> COURSES=List.of("札幌","函館","福島","新潟","東京","中山","中京","京都","阪神","小倉");
    record Event(String key,LocalDate date,String kind,String course,String name){}
    static List<Event> parse(String ics,int year,String kind){
        if(!ics.contains("BEGIN:VCALENDAR") || !ics.contains("END:VCALENDAR"))
            throw new IllegalArgumentException("Invalid iCalendar");
        Map<String,Event> events=new LinkedHashMap<>();
        Map<String,String> fields=null;
        for(String line:ics.replace("\r\n","\n").replace("\r","\n").replaceAll("\n[ \\t]","").split("\n")){
            if(line.equals("BEGIN:VEVENT")){fields=new HashMap<>();continue;}
            if(line.equals("END:VEVENT")){
                if(fields!=null){
                    for(Event event:convert(fields,year,kind))events.put(event.key(),event);
                    fields=null;
                }
                continue;
            }
            if(fields==null)continue;
            int colon=line.indexOf(':');
            if(colon<0)continue;
            String key=line.substring(0,colon).split(";",2)[0].toUpperCase(Locale.ROOT);
            fields.putIfAbsent(key,line.substring(colon+1));
        }
        return List.copyOf(events.values());
    }
    private static List<Event> convert(Map<String,String> f,int year,String kind){
        String dt=f.get("DTSTART"),name=unescape(f.get("SUMMARY")).strip();
        if(dt==null || name.isBlank())throw new IllegalArgumentException("Calendar event missing DTSTART or SUMMARY");
        LocalDate date=LocalDate.parse(dt.substring(0,8),DateTimeFormatter.BASIC_ISO_DATE);
        if(dt.matches("\\d{8}T\\d{6}Z"))
            date=LocalDateTime.parse(dt.substring(0,15),DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
                .atZone(ZoneOffset.UTC).withZoneSameInstant(ZoneId.of("Asia/Tokyo")).toLocalDate();
        if(date.getYear()!=year)return List.of();
        String location=normalized(unescape(f.get("LOCATION")));
        String summary=normalized(name);
        var courses=new ArrayList<String>();
        for(String course:COURSES){
            if(location.contains(course) || ("MEETING".equals(kind)&&summary.contains(course))
                || summary.contains("("+course+")") || summary.contains(course+"競馬場"))
                courses.add(course);
        }
        if(courses.isEmpty())courses.add(null);
        var events=new ArrayList<Event>();
        for(String course:courses){
            String identity=kind+"|"+date+"|"+Objects.toString(f.get("UID"),name)+"|"+Objects.toString(course,"")+"|"+name;
            try{
                String key=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8)));
                events.add(new Event(key,date,kind,course,name));
            }catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
        }
        return events;
    }
    private static String normalized(String s){return Normalizer.normalize(s,Normalizer.Form.NFKC);}
    static String unescape(String s){
        if(s==null)return "";
        var out=new StringBuilder();
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            if(c=='\\'&&i+1<s.length()){
                char n=s.charAt(++i);out.append(n=='n'||n=='N'?'\n':n);
            }else out.append(c);
        }
        return out.toString();
    }
}
