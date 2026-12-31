package urabus.horse;

import java.io.IOException;
import java.net.URI;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import org.jsoup.Jsoup;
import org.jsoup.Connection;
import org.jsoup.nodes.*;
import org.springframework.stereotype.Component;

/** Follows only published JRA navigation, never fabricates CNAME checksums. */
@Component
class JraWebClient {
    static final String BASE="https://www.jra.go.jp";
    private static final Pattern ACTION=Pattern.compile("doAction\\(\\s*['\"](/JRADB/access[DSOUK]\\.html)['\"]\\s*,\\s*['\"]([A-Za-z0-9]+/[A-Fa-f0-9]{2})['\"]");
    private static final Pattern TOKEN=Pattern.compile("[A-Za-z0-9]+/[A-Fa-f0-9]{2}");
    record Link(String path,String code,boolean post){
        Link{
            if(!path.matches("/JRADB/access[DSOUK]\\.html")||!TOKEN.matcher(code).matches())
                throw new IllegalArgumentException("Invalid JRA link");
        }
    }
    static final Link ARCHIVE=new Link("/JRADB/accessS.html","pw01skl00999999/B3",true);
    static final Link RESULTS=new Link("/JRADB/accessS.html","pw01sli00/AF",true);
    static final Link ENTRIES=new Link("/JRADB/accessD.html","pw01dli00/F3",true);
    static Optional<Link> link(Element e){
        var m=ACTION.matcher(e.attr("onclick"));
        if(m.find())return Optional.of(new Link(m.group(1),m.group(2),true));
        String href=e.attr("href");
        if(href.isBlank()||href.equals("#"))return Optional.empty();
        try{
            URI u=URI.create(BASE).resolve(href);
            if(!"https".equals(u.getScheme())||!"www.jra.go.jp".equals(u.getHost())||u.getPort()!=-1||u.getUserInfo()!=null||
                !u.getPath().matches("/JRADB/access[DSOUK]\\.html")||u.getQuery()==null||!u.getQuery().startsWith("CNAME="))return Optional.empty();
            String code=u.getQuery().substring(6);
            return TOKEN.matcher(code).matches()?Optional.of(new Link(u.getPath(),code,false)):Optional.empty();
        }catch(IllegalArgumentException ex){return Optional.empty();}
    }
    /** The official search page publishes its month codes and current-month boundary in script.
     * Read those values, rather than deriving or hardcoding checksums. */
    static Link archiveMonth(Document doc,YearMonth month){
        String yearMonth=month.format(java.time.format.DateTimeFormatter.ofPattern("uuuuMM"));
        String key=yearMonth.substring(2);
        for(Element script:doc.select("script")){
            String source=script.data();
            var boundary=Pattern.compile("yearMonth\\s*=\\s*['\"]([0-9]{6})['\"]").matcher(source);
            var code=Pattern.compile("objParam\\[\\s*['\"]"+key+"['\"]\\s*\\]\\s*=\\s*['\"]([A-Fa-f0-9]{2})['\"]").matcher(source);
            if(boundary.find()&&code.find()&&source.contains("pw01skl00")&&source.contains("pw01skl10")){
                return new Link(ARCHIVE.path(),"pw01skl"+(yearMonth.compareTo(boundary.group(1))>=0?"00":"10")+yearMonth+"/"+code.group(1),true);
            }
        }
        throw new IllegalArgumentException("JRA archive month not published: "+month);
    }
    static boolean archiveMatches(Document doc,YearMonth month){
        return doc.title().contains("過去レース結果検索")
            && doc.select("select#kaisaiY_list option[selected]").val().equals(Integer.toString(month.getYear()))
            && doc.select("select#kaisaiM_list option[selected]").val().equals(String.format(java.util.Locale.ROOT,"%02d",month.getMonthValue()));
    }
    static Optional<LocalDate> date(Link link){
        // Date is the last YYYYMMDD portion of the published navigation token.
        var m=Pattern.compile("((?:19|20)[0-9]{6})(?:[A-Z])?/[A-Fa-f0-9]{2}$").matcher(link.code());
        if(!m.find())return Optional.empty();
        try{return Optional.of(LocalDate.parse(m.group(1),java.time.format.DateTimeFormatter.BASIC_ISO_DATE));}
        catch(DateTimeException e){return Optional.empty();}
    }
    static List<Link> meetings(Document doc,String mode,LocalDate from,LocalDate to){
        var links=new LinkedHashSet<Link>();
        for(Element e:doc.select("a[onclick],a[href]")){
            if(!e.text().replaceAll("\\s","").matches("^[0-9]+回(?:札幌|函館|福島|新潟|東京|中山|中京|京都|阪神|小倉)[0-9]+日$"))continue;
            link(e).filter(l->l.code().contains(mode+"rl")).ifPresent(l->date(l).filter(d->!d.isBefore(from)&&!d.isAfter(to)).ifPresent(d->links.add(l)));
        }
        return List.copyOf(links);
    }
    static List<Link> races(Document doc,String mode){
        var links=new LinkedHashSet<Link>();
        var candidates=doc.select("#race_list a[onclick],#race_list a[href]");
        if(candidates.isEmpty())candidates=doc.select("#contentsBody a[onclick],#contentsBody a[href]");
        for(Element e:candidates)link(e).filter(l->l.code().contains(mode+"de")).ifPresent(links::add);
        return List.copyOf(links);
    }
    static Optional<Link> odds(Document doc){
        for(Element e:doc.select(".race_related_link a[onclick],.race_related_link a[href]")){
            var l=link(e).filter(x->x.path().equals("/JRADB/accessO.html")&&x.code().contains("ou"));
            if(l.isPresent())return l;
        }
        return Optional.empty();
    }
    /** One session per task. Low-rate, bounded requests. No retries on denied/limited access. */
    class Session {
        private int requests;
        private long last;
        private static final int MAX=180;
        boolean canFetch(int count){return requests+count<=MAX;}
        Document get(Link link) throws IOException,InterruptedException {
            if(++requests>MAX)throw new IOException("JRA request limit reached; continue on next run");
            long wait=1100-(System.currentTimeMillis()-last);
            if(wait>0)Thread.sleep(wait);
            last=System.currentTimeMillis();
            var req=Jsoup.connect(BASE+link.path()).userAgent("HorseRacingPredictionSystem/1.0 (personal data import)")
                .timeout(20000).maxBodySize(4*1024*1024).followRedirects(false).ignoreHttpErrors(true);
            if(link.post()) req.method(Connection.Method.POST).data("cname",link.code()).referrer(BASE+"/keiba/");
            else req.url(BASE+link.path()+"?CNAME="+link.code());
            var res=req.execute();
            if(res.statusCode()!=200)throw new IOException("JRA HTTP "+res.statusCode());
            Document d=res.parse();
            if(d.title().contains("File Not Found")||d.text().contains("該当するページが見つかりません"))throw new IOException("JRA page not available");
            return d;
        }
    }
    Session session(){return new Session();}
    Document jockeyRoster(boolean retired) throws IOException {
        String path=retired?"/datafile/meikan/jretirement.html":"/datafile/meikan/young.html";
        var res=Jsoup.connect(BASE+path).userAgent("HorseRacingPredictionSystem/1.0 (personal data import)")
            .timeout(20000).maxBodySize(4*1024*1024).followRedirects(false).ignoreHttpErrors(true).execute();
        if(res.statusCode()!=200)throw new IOException("JRA roster HTTP "+res.statusCode());
        return res.parse();
    }
}
