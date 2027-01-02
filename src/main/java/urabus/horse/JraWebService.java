package urabus.horse;

import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
class JraWebService {
    private static final Logger log=LoggerFactory.getLogger(JraWebService.class);
    private final JraWebClient client;private final JraWebStore store;
    JraWebService(JraWebClient client,JraWebStore store){this.client=client;this.store=store;}
    int jockeys() throws Exception {
        var profiles=new ArrayList<>(JraWebParser.jockeyProfiles(client.jockeyRoster(false),false));
        Thread.sleep(1100);
        profiles.addAll(JraWebParser.jockeyProfiles(client.jockeyRoster(true),true));
        return store.jockeyProfiles(profiles);
    }
    int results(LocalDate from,LocalDate through) throws Exception {
        var session=client.session();
        var root=session.get(JraWebClient.RESULTS);
        if(!root.text().contains("レース結果"))throw new IllegalStateException("JRA results index not recognized");
        int count=0,errors=0;
        for(var meeting:JraWebClient.meetings(root,"s",from,through)){
            var list=session.get(meeting);
            var links=JraWebClient.races(list,"s");
            if(links.isEmpty())throw new IllegalStateException("JRA result list format changed");
            for(var link:links){
                LocalDate date=JraWebClient.date(link).orElseThrow();
                if(date.isBefore(from)||date.isAfter(through)||store.complete(date,link.code()))continue;
                try{
                    var doc=session.get(link);
                    var result=JraWebParser.parse(doc,"RESULT",Instant.now());
                    if(!result.header().date().equals(date))throw new IllegalArgumentException("JRA date mismatch");
                    JraWebParser.Bundle odds=null;
                    var oddsLink=JraWebClient.odds(doc);
                    if(oddsLink.isPresent()){
                        try{odds=JraWebParser.parse(session.get(oddsLink.get()),"ODDS",Instant.now());}
                        catch(IllegalArgumentException e){errors++;log.warn("JRA final odds parsing failed: {}",link.code());}
                        catch(java.io.IOException e){store.save(result,null,link.code());throw e;}
                    }
                    count+=store.save(result,odds,link.code());
                }catch(IllegalArgumentException e){
                    errors++;log.warn("JRA result parse failed {}: {}",link.code(),e.getMessage());
                }
            }
        }
        if(errors>0)throw new IllegalStateException("JRA result partial: "+count+" saved; "+errors+" parse failures");
        return count;
    }
    record AnnualReport(int saved,int months,int targetMonths,int errors,boolean paused,String note,boolean halted){
        AnnualReport(int saved,int months,int targetMonths,int errors,boolean paused,String note){
            this(saved,months,targetMonths,errors,paused,note,false);
        }
    }
    @FunctionalInterface interface AnnualListener {void update(int saved,int months,int targetMonths,String message);}
    AnnualReport annualResults(int year,LocalDate today,AnnualListener listener) throws InterruptedException {
        return annualResults(year,1,12,today,listener);
    }
    AnnualReport annualResults(int year,int fromMonth,int toMonth,LocalDate today,AnnualListener listener) throws InterruptedException {
        if(fromMonth<1||toMonth>12||fromMonth>toMonth)throw new IllegalArgumentException("Invalid import month range");
        int last=Math.min(toMonth,year<today.getYear()?12:year==today.getYear()?today.getMonthValue():0);
        if(last<fromMonth)return new AnnualReport(0,0,0,0,false,"指定期間に公開済みの確定結果なし");
        int target=last-fromMonth+1;
        int targetMask=((1<<target)-1)<<(fromMonth-1);
        boolean fullYear=fromMonth==1&&toMonth==12;
        var progress=fullYear?store.annualProgress(year,targetMask):store.periodProgress(year,fromMonth,toMonth,targetMask);
        return annualResults(year,fromMonth,last,targetMask,today,listener,progress,client.session(),fullYear);
    }
    // One rate-limited session for the entire range; automatically pause between batches.
    AnnualReport rangeResults(int fromYear,int throughYear,LocalDate today,AnnualListener listener) throws InterruptedException{
        if(fromYear<AnnualScheduleService.FIRST_YEAR||throughYear>today.getYear()||fromYear>throughYear)
            throw new IllegalArgumentException("Invalid historical year range");
        record YearWork(int year,int last,int mask,JraWebStore.AnnualProgress progress){}
        var work=new ArrayList<YearWork>();
        int target=0,done=0,saved=0,errors=0;
        for(int year=fromYear;year<=throughYear;year++){
            int last=year==today.getYear()?today.getMonthValue():12;
            int mask=(1<<last)-1;
            var checkpoint=store.annualProgressForRange(year);
            work.add(new YearWork(year,last,mask,checkpoint));
            target+=last;done+=Integer.bitCount(checkpoint.completedMask()&mask);
        }
        var session=client.session();
        session.enableAutoContinuation();
        final int totalMonths=target;
        for(var y:work){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            int already=Integer.bitCount(y.progress().completedMask()&y.mask());
            if(already==y.last())continue;
            final int before=done-already,priorSaved=saved;
            var report=annualResults(y.year(),1,y.last(),y.mask(),today,
                (n,m,t,note)->listener.update(priorSaved+n,before+m,totalMonths,y.year()+"年 "+note),
                y.progress(),session,true);
            done=before+report.months();saved+=report.saved();errors+=report.errors();
            if(report.halted()||report.paused())return new AnnualReport(saved,done,target,errors,report.paused(),
                y.year()+"年で"+(report.paused()?"通信上限に到達":"通信・取得が中断")+"："+report.note()+"（"+session.progress()+"）。同じ開始年・終了年で再開してください",report.halted());
        }
        listener.update(saved,done,target,"対象期間の処理終了 ｜ "+session.progress());
        return new AnnualReport(saved,done,target,errors,false,
            (done==target&&errors==0?"全対象月確認済み（取得済みデータは保持）":"未確認月・取得エラーあり：同じ開始年・終了年で再開してください")+" ｜ "+session.progress());
    }
    private AnnualReport annualResults(int year,int fromMonth,int last,int targetMask,LocalDate today,AnnualListener listener,
            JraWebStore.AnnualProgress progress,JraWebClient.Session session,boolean fullYear) throws InterruptedException {
        int target=Integer.bitCount(targetMask);
        var generation=progress.generation();
        int mask=progress.completedMask(),saved=0,errors=0;
        try{
            if((mask&targetMask)==targetMask)return new AnnualReport(0,target,target,0,false,"対象月は確認済み");
            if(!session.canFetch(1))return new AnnualReport(0,Integer.bitCount(mask&targetMask),target,0,true,"通信上限：同じ期間で再開してください");
            var root=fetchProgress(session,JraWebClient.ARCHIVE,listener,saved,Integer.bitCount(mask&targetMask),target,year+"年の開催一覧を取得中");
            for(int month=fromMonth;month<=last;month++){
                if((mask&(1<<(month-1)))!=0)continue;
                var period=YearMonth.of(year,month);
                LocalDate from=period.atDay(1),through=period.atEndOfMonth();
                if(through.isAfter(today))through=today;
                listener.update(saved,Integer.bitCount(mask&targetMask),target,period+" の開催一覧を確認中 ｜ "+session.progress());
                if(!session.canFetch(1))return new AnnualReport(saved,Integer.bitCount(mask&targetMask),target,errors,true,"通信上限：同じ年・開始月・終了月で再実行してください");
                try{
                var index=JraWebClient.archiveMatches(root,period)?root:fetchProgress(session,JraWebClient.archiveMonth(root,period),listener,saved,Integer.bitCount(mask&targetMask),target,period+" の開催一覧を取得中");
                if(!JraWebClient.archiveMatches(index,period))throw new IllegalStateException("JRA archive month mismatch: "+period);
                var meetings=JraWebClient.meetings(index,"s",from,through);
                if(meetings.isEmpty()&&period.isBefore(YearMonth.from(today)))
                    throw new IllegalStateException("JRA archive has no recognized meetings: "+period);
                int monthErrors=0;
                for(var meeting:meetings){
                    try{
                    if(!session.canFetch(1))return new AnnualReport(saved,Integer.bitCount(mask&targetMask),target,errors,true,"通信上限：同じ年・開始月・終了月で再実行してください");
                    LocalDate meetingDate=JraWebClient.date(meeting).orElseThrow();
                    String meetingLabel=JraWebClient.navigationText(index,meeting);
                    var meetingDoc=fetchProgress(session,meeting,listener,saved,Integer.bitCount(mask&targetMask),target,
                        meetingDate+" "+meetingLabel+" レース一覧を取得中");
                    var links=JraWebClient.races(meetingDoc,"s");
                    if(links.isEmpty())throw new IllegalStateException("JRA archive race list format changed");
                    for(var link:links){
                        LocalDate date=JraWebClient.date(link).orElseThrow();
                        if(date.isBefore(from)||date.isAfter(through)||(fullYear?store.annualChecked(generation,link.code()):store.periodChecked(generation,link.code())))continue;
                        // Allow a result plus one optional odds request; never exceed the session cap.
                        if(!session.canFetch(2))return new AnnualReport(saved,Integer.bitCount(mask&targetMask),target,errors,true,"通信上限：同じ年・開始月・終了月で再実行してください");
                        try{
                            String nav=JraWebClient.navigationText(meetingDoc,link);
                            String label=date+" "+meetingLabel+(nav.isBlank()?"":" "+nav)+" 詳細取得中";
                            var doc=fetchProgress(session,link,listener,saved,Integer.bitCount(mask&targetMask),target,label);
                            var result=JraWebParser.parse(doc,"RESULT",Instant.now());
                            if(!result.header().date().equals(date))throw new IllegalArgumentException("JRA date mismatch");
                            var header=result.header();
                            String raceLabel=header.date()+" "+header.course()+" "+header.number()+"R "+header.name();
                            listener.update(saved,Integer.bitCount(mask&targetMask),target,raceLabel+" ｜ 結果解析完了 ｜ "+session.progress());
                            JraWebParser.Bundle odds=null;
                            // Official results already contain final single-win odds for many races.
                            var priced=new HashSet<>(result.odds().stream().map(Feed.Odds::horseKey).toList());
                            boolean allPriced=result.entries().stream().filter(e->!"SCRATCHED".equals(e.status())).allMatch(e->priced.contains(e.horseKey()));
                            var oddsLink=JraWebClient.odds(doc);
                            if(!allPriced&&oddsLink.isPresent()){
                                try{odds=JraWebParser.parse(fetchProgress(session,oddsLink.get(),listener,saved,Integer.bitCount(mask&targetMask),target,raceLabel+" オッズ取得中"),"ODDS",Instant.now());}
                                catch(IllegalArgumentException e){
                                    saved+=store.save(result,null,link.code());
                                    markChecked(fullYear,generation,link.code());
                                    errors++;
                                    log.warn("Annual JRA odds parse failure {}: {}",link.code(),e.getMessage());
                                    continue;
                                }catch(java.io.IOException e){
                                    saved+=store.save(result,null,link.code());
                                    markChecked(fullYear,generation,link.code());
                                    throw e;
                                }
                            }
                            try{saved+=store.save(result,odds,link.code());}
                            catch(IllegalArgumentException e){
                                if(odds==null)throw e;
                                saved+=store.save(result,null,link.code());
                                markChecked(fullYear,generation,link.code());
                                errors++;
                                log.warn("Annual JRA odds/result mismatch {}: {}",link.code(),e.getMessage());
                                continue;
                            }
                            // Even when the official site has no odds link, a successfully parsed result is saved.
                            markChecked(fullYear,generation,link.code());
                            listener.update(saved,Integer.bitCount(mask&targetMask),target,raceLabel+" ｜ 登録・更新完了 ｜ "+session.progress());
                        }catch(IllegalArgumentException e){monthErrors++;errors++;log.warn("Annual JRA result parse failure {}: {}",link.code(),e.getMessage());}
                    }
                    listener.update(saved,Integer.bitCount(mask&targetMask),target,JraWebClient.date(meeting).orElseThrow()+" の開催確認済み ｜ "+session.progress());
                    }catch(IllegalArgumentException|IllegalStateException e){
                        monthErrors++;errors++;
                        log.warn("JRA archive meeting {} failed: {}",meeting.code(),e.getMessage());
                    }
                }
                if(monthErrors==0){
                    if(fullYear)store.annualMonthDone(year,generation,month);
                    else store.periodMonthDone(generation,month);
                    mask|=1<<(month-1);
                }
                listener.update(saved,Integer.bitCount(mask&targetMask),target,period+" の処理終了（解析失敗 "+monthErrors+"件） ｜ "+session.progress());
                }catch(IllegalArgumentException|IllegalStateException e){
                    // A malformed month index or meeting must not strand the remainder of the year.
                    errors++;
                    log.warn("JRA archive month {} failed: {}",period,e.getMessage());
                    listener.update(saved,Integer.bitCount(mask&targetMask),target,month+"月で取得・解析失敗：次の月へ進みます");
                }
            }
            return new AnnualReport(saved,Integer.bitCount(mask&targetMask),target,errors,false,errors==0?"公開済みレース結果の確認完了":"レース詳細またはオッズの取得・解析失敗あり：同じ年・開始月・終了月で再実行してください");
        }catch(java.io.IOException|IllegalArgumentException|IllegalStateException e){
            log.warn("Annual JRA archive {} stopped: {}",year,e.getMessage());
            return new AnnualReport(saved,Integer.bitCount(mask&targetMask),target,errors+1,false,"取得・解析中断："+session.context()+"。同じ期間で再実行してください",true);
        }
    }
    private static org.jsoup.nodes.Document fetchProgress(JraWebClient.Session session,JraWebClient.Link link,
            AnnualListener listener,int saved,int months,int target,String label)throws java.io.IOException,InterruptedException{
        return session.get(link,label,note->listener.update(saved,months,target,note));
    }
    private void markChecked(boolean fullYear,UUID generation,String token){
        if(fullYear)store.annualCheckedSave(generation,token);
        else store.periodCheckedSave(generation,token);
    }
    int upcoming(LocalDate from,LocalDate through,boolean nextDayOdds) throws Exception {
        var session=client.session();
        var root=session.get(JraWebClient.ENTRIES);
        if(!root.text().contains("出馬表"))throw new IllegalStateException("JRA entry index not recognized");
        int count=0,errors=0;
        for(var meeting:JraWebClient.meetings(root,"d",from,through)){
            var list=session.get(meeting);
            var links=JraWebClient.races(list,"d");
            if(links.isEmpty())continue; // Entries not released yet.
            for(var link:links){
                if(JraWebClient.date(link).filter(date->!date.isBefore(from)&&!date.isAfter(through)).isEmpty())continue;
                try{
                    var doc=session.get(link);
                    var oddsLink=JraWebClient.odds(doc);
                    JraWebParser.Bundle odds=null;
                    if(oddsLink.isPresent()&&nextDayOdds){
                        try{odds=JraWebParser.parse(session.get(oddsLink.get()),"ODDS",Instant.now());}
                        catch(IllegalArgumentException e){log.info("JRA odds not published or table changed for {}",link.code());}
                    }
                    JraWebParser.Bundle entry;
                    try{entry=JraWebParser.parse(doc,"ENTRY",Instant.now());}
                    catch(IllegalArgumentException e){if(odds==null){errors++;continue;}entry=odds;}
                    if(!entry.header().date().equals(JraWebClient.date(link).orElseThrow()))throw new IllegalArgumentException("JRA entry date mismatch");
                    if(nextDayOdds&&(odds==null||odds.odds().isEmpty()))continue;
                    store.save(entry,odds,null);count++;
                }catch(IllegalArgumentException e){errors++;log.warn("JRA entry parse failed {}: {}",link.code(),e.getMessage());}
            }
        }
        if(errors>0)throw new IllegalStateException("JRA entry partial: "+count+" saved; "+errors+" not parsed");
        return count;
    }
}
