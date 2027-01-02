package urabus.horse;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.Objects;

@Controller
public class HorseListController {
    private final HorseListRepository repository;
    private final HorseIdentityRefreshService identities;
    HorseListController(HorseListRepository repository,HorseIdentityRefreshService identities) { this.repository=repository;this.identities=identities; }

    @GetMapping("/horses")
    String horses(@RequestParam(name="q",defaultValue="") String q,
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
        model.addAttribute("pageSize",HorseListRepository.PAGE_SIZE);
        model.addAttribute("identityRunning",identities.running());
        boolean ready=repository.identityInitialized();
        model.addAttribute("identityReady",ready);
        String message=identities.message();
        model.addAttribute("identityMessage",ready&&message.startsWith("統合未実行")?"統合済みの集計を利用しています":message);
        return "horses";
    }
    @PostMapping("/horses/merge")
    String merge(RedirectAttributes redirect){
        redirect.addFlashAttribute("mergeNotice",identities.start()?"統合・再集計を開始しました。完了後に画面を更新してください。":"統合処理中です。");
        return "redirect:/horses";
    }
    @org.springframework.transaction.annotation.Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    @GetMapping("/horses/history")
    String history(@RequestParam("id") String id,@RequestParam(name="fragment",defaultValue="false") boolean fragment,Model model){
        if(id.isBlank()||id.length()>512)throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var horse=repository.detail(id);
        if(horse==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        model.addAttribute("horse",horse);
        model.addAttribute("identityReady",repository.identityInitialized());
        model.addAttribute("runs",repository.history(Objects.toString(horse.get("identity_key"))));
        return fragment?"horse-history :: content":"horse-history";
    }
}
