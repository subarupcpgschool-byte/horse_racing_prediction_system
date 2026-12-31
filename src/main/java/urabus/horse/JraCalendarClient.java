package urabus.horse;

import java.io.*;
import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;
import org.springframework.stereotype.Component;

/** Official personal-use JRA iCalendar ZIP endpoints, not an unofficial race JSON API. */
@Component
class JraCalendarClient {
    static final String BASE="https://www.jra.go.jp";
    static final int LIMIT=8*1024*1024;
    static URI url(int year,String kind){
        if(year<1988||year>2100)throw new IllegalArgumentException("Invalid year");
        String prefix=switch(kind){case "MEETING"->"jrakaisai";case "GRADE"->"jrarace";default->throw new IllegalArgumentException("Invalid calendar kind");};
        return URI.create(BASE+"/keiba/common/calendar/"+prefix+year+".zip");
    }
    List<JraCalendarParser.Event> fetch(int year,String kind) throws IOException,InterruptedException {
        URI uri=url(year,kind);
        var connection=(HttpURLConnection)uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(45000);
        connection.setRequestProperty("User-Agent","HorseRacingPredictionSystem/1.0 (personal calendar import)");
        connection.setRequestProperty("Accept","application/zip, application/octet-stream");
        try{
            int status=connection.getResponseCode();
            if(status!=200)throw new IOException("JRA calendar HTTP "+status);
            try(var body=connection.getInputStream()){
                byte[] bytes=body.readNBytes(LIMIT+1);
                if(bytes.length>LIMIT)throw new IOException("JRA calendar ZIP too large");
                return parseZip(bytes,year,kind);
            }
        }finally{connection.disconnect();}
    }
    static List<JraCalendarParser.Event> parseZip(byte[] bytes,int year,String kind) throws IOException {
        var events=new ArrayList<JraCalendarParser.Event>();
        int total=0,count=0;
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes),Charset.forName("Windows-31J"))){
            for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){
                if(++count>100)throw new IOException("Too many ZIP entries");
                byte[] data=zip.readNBytes(LIMIT-total+1);
                total+=data.length;
                if(total>LIMIT)throw new IOException("JRA expanded ZIP too large");
                if(!entry.isDirectory()&&entry.getName().toLowerCase(Locale.ROOT).endsWith(".ics")
                    &&!entry.getName().contains("__MACOSX")){
                    String ics;
                    try{ics=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();}
                    catch(CharacterCodingException e){ics=new String(data,Charset.forName("Windows-31J"));}
                    events.addAll(JraCalendarParser.parse(ics,year,kind));
                }
                zip.closeEntry();
            }
        }
        if(events.isEmpty())throw new IOException("JRA calendar contained no target-year events");
        var unique=new LinkedHashMap<String,JraCalendarParser.Event>();
        for(var e:events)unique.put(e.key(),e);
        return List.copyOf(unique.values());
    }
}
