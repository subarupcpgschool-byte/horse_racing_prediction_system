package urabus.horse;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class JockeyListController {
    private final JockeyListRepository repository;
    JockeyListController(JockeyListRepository repository){this.repository=repository;}
    @GetMapping("/jockeys")
    String jockeys(@RequestParam(name="q",defaultValue="") String q,
                   @RequestParam(name="includeRetired",defaultValue="false") boolean includeRetired,
                   @RequestParam(name="includeOverseas",defaultValue="false") boolean includeOverseas,
                   @RequestParam(name="sort",defaultValue="winRate") String sort,
                   @RequestParam(name="direction",defaultValue="desc") String direction,
                   @RequestParam(name="page",defaultValue="1") long page, Model model) {
        q=q.strip();
        if(q.length()>100)q=q.substring(0,100);
        if(!List.of("winRate","wins","expectation").contains(sort))sort="winRate";
        direction="asc".equals(direction)?"asc":"desc";
        var result=repository.find(q,includeRetired,includeOverseas,sort,direction,page);
        long start=Math.max(1,Math.min(result.page()-3,result.pageCount()-6));
        long end=Math.min(result.pageCount(),start+6);
        var pages=new ArrayList<Long>();
        for(long i=start;i<=end;i++)pages.add(i);
        model.addAttribute("q",q);
        model.addAttribute("includeRetired",includeRetired);
        model.addAttribute("includeOverseas",includeOverseas);
        model.addAttribute("sort",sort);
        model.addAttribute("direction",direction);
        model.addAttribute("result",result);
        model.addAttribute("pages",pages);
        model.addAttribute("pageSize",JockeyListRepository.PAGE_SIZE);
        return "jockeys";
    }
}
