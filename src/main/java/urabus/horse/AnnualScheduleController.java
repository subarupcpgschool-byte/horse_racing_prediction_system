package urabus.horse;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AnnualScheduleController {
    private final AnnualScheduleService annual;
    private final RaceRepository repo;
    AnnualScheduleController(AnnualScheduleService annual,RaceRepository repo){this.annual=annual;this.repo=repo;}

    @PostMapping("/sync/annual")
    String start(@RequestParam(name="year") int year,@RequestParam(name="fromMonth",defaultValue="1") int fromMonth,@RequestParam(name="toMonth",defaultValue="12") int toMonth,RedirectAttributes redirect){
        var result=annual.start(year,fromMonth,toMonth);
        String message=switch(result){
            case STARTED -> year+"年"+fromMonth+"〜"+toMonth+"月の取得を開始しました。";
            case BUSY -> "ほかの更新処理が実行中です。完了後に再実行してください。";
            case NOT_CONFIGURED -> "取得元が未設定です。設定画面で取得元を指定してください。";
            case INVALID_PERIOD -> "開始月・終了月を1〜12月の範囲で指定してください。";
            case INVALID_YEAR -> "選択できる対象年を指定してください。";
            case FAILED -> "年間取得を開始できませんでした。DB接続・実行ログをご確認ください。";
        };
        redirect.addFlashAttribute("annualNotice",message);
        redirect.addFlashAttribute("annualNoticeError",result!=AnnualScheduleService.Start.STARTED);
        redirect.addAttribute("year",year);
        redirect.addAttribute("fromMonth",fromMonth);
        redirect.addAttribute("toMonth",toMonth);

        return "redirect:/";
    }
    @PostMapping("/sync/jra/range")
    String range(@RequestParam(name="fromYear") int fromYear,@RequestParam(name="throughYear") int throughYear,RedirectAttributes redirect){
        var result=annual.startRange(fromYear,throughYear);
        String message=switch(result){
            case STARTED -> fromYear+"〜"+throughYear+"年のJRAレース詳細取得を開始しました。180リクエストごとに5秒待機し自動再開します。";
            case BUSY -> "ほかの更新処理が実行中です。完了後に再実行してください。";
            case NOT_CONFIGURED -> "JRA公式の取得元を設定してください。";
            case INVALID_YEAR, INVALID_PERIOD -> "開始年・終了年を対象範囲内で指定してください。";
            case FAILED -> "複数年取得を開始できませんでした。DB接続・実行ログをご確認ください。";
        };
        redirect.addFlashAttribute("annualNotice",message);
        redirect.addFlashAttribute("annualNoticeError",result!=AnnualScheduleService.Start.STARTED);
        redirect.addAttribute("rangeFromYear",fromYear);
        redirect.addAttribute("rangeThroughYear",throughYear);
        return "redirect:/";
    }
    @PostMapping("/sync/jra/recent")
    String recent(RedirectAttributes redirect){
        var result=annual.startRecent();
        redirect.addFlashAttribute("annualNotice",result==AnnualScheduleService.Start.STARTED?"JRA直近の公開レース情報の取得を開始しました。":"取得を開始できませんでした。JRAモード・処理状況を確認してください。");
        redirect.addFlashAttribute("annualNoticeError",result!=AnnualScheduleService.Start.STARTED);
        return "redirect:/";
    }
    @GetMapping("/sync/annual/status")
    String status(Model model){
        var job=repo.jobs().stream().filter(r->AnnualScheduleService.TASK.equals(r.get("task"))).findFirst().orElse(null);
        model.addAttribute("annualJob",job);
        model.addAttribute("annualRunning",annual.isRunning());
        return "annual-status :: status";
    }
}
