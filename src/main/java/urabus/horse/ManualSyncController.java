package urabus.horse;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class ManualSyncController {
    private final ManualSyncService manual;
    ManualSyncController(ManualSyncService manual){this.manual=manual;}
    @PostMapping("/sync/daily")
    String start(@RequestParam(name="includeNar",defaultValue="false") boolean includeNar,RedirectAttributes flash){
        boolean started=manual.start(includeNar);
        flash.addFlashAttribute("manualNotice",started?"一括更新を開始しました。":"他の更新処理が実行中です。完了後に再実行してください。");
        return "redirect:/";
    }
    @GetMapping("/sync/daily/status")
    @ResponseBody ManualSyncService.Status status(){return manual.status();}
}
