package urabus.horse;
import java.time.YearMonth;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class NarImportController {
    private final NarImportService service;private final NarStore store;
    NarImportController(NarImportService service,NarStore store){this.service=service;this.store=store;}
    @GetMapping("/nar") String page(Model m){
        m.addAttribute("from",NarImportService.FIRST);m.addAttribute("through",YearMonth.now(NarImportService.JST));
        m.addAttribute("running",service.running());m.addAttribute("enabled",service.enabled());m.addAttribute("message",service.message());
        m.addAttribute("progress",store.progress());m.addAttribute("totals",store.totals());return "nar";
    }
    @PostMapping("/nar/start") String start(@RequestParam("from") String from,@RequestParam("through") String through,
        @RequestParam(name="odds",defaultValue="false") boolean odds,@RequestParam(name="force",defaultValue="false") boolean force,
        @RequestParam(name="accepted",defaultValue="false") boolean accepted,RedirectAttributes flash){
        try{
            if(!accepted)throw new IllegalArgumentException("NAR利用規約を確認してください");
            if(!service.start(YearMonth.parse(from),YearMonth.parse(through),odds,force))flash.addFlashAttribute("notice","実行中です");
        }catch(Exception e){flash.addFlashAttribute("notice","開始できません： "+e.getMessage());}
        return "redirect:/nar";
    }
    @PostMapping("/nar/stop") String stop(){service.stop();return "redirect:/nar";}
    @PostMapping("/nar/rebuild") String rebuild(){service.rebuild();return "redirect:/nar";}
}
