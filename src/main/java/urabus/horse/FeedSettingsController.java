package urabus.horse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class FeedSettingsController {
    private static final String CSRF="feedSettingsCsrf", UNLOCKED="feedSettingsUntil", RETRY="feedSettingsRetry";
    private static final String RESET_PLAN="databaseResetPlan", RESET_NONCE="databaseResetNonce", RESET_UNTIL="databaseResetUntil";
    private static final String RESET_PHRASE="全データ初期化";
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(FeedSettingsController.class);
    private final FeedSettingsService settings;
    private final SyncSettings defaults;
    private final DatabaseResetService databaseReset;
    private final String adminPassword;

    FeedSettingsController(FeedSettingsService settings,SyncSettings defaults,DatabaseResetService databaseReset,
                           @Value("${racing.settings.admin-password:}") String adminPassword){
        this.settings=settings;this.defaults=defaults;this.databaseReset=databaseReset;this.adminPassword=adminPassword;
    }

    private boolean adminConfigured(){return adminPassword!=null&&adminPassword.length()>=12&&adminPassword.length()<=256;}
    private boolean unlocked(HttpSession session){
        return adminConfigured() && session.getAttribute(UNLOCKED) instanceof Long until && until>Instant.now().getEpochSecond();
    }
    private static String csrf(HttpSession session){
        if(session.getAttribute(CSRF) instanceof String value)return value;
        String value=UUID.randomUUID().toString();session.setAttribute(CSRF,value);return value;
    }
    private static boolean equal(String a,String b){
        return a!=null&&b!=null&&MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8),b.getBytes(StandardCharsets.UTF_8));
    }
    private static boolean validCsrf(HttpSession session,String value){
        return session.getAttribute(CSRF) instanceof String stored && equal(stored,value);
    }
    private static String notice(RedirectAttributes redirect,String text,boolean error){
        redirect.addFlashAttribute("settingsNotice",text);
        redirect.addFlashAttribute("settingsError",error);
        return "redirect:/settings";
    }
    @GetMapping("/settings")
    String view(HttpSession session,HttpServletResponse response,Model model){
        response.setHeader("Cache-Control","no-store");
        boolean unlocked=unlocked(session);
        model.addAttribute("adminConfigured",adminConfigured());
        model.addAttribute("unlocked",unlocked);
        model.addAttribute("csrfToken",csrf(session));
        if(unlocked){
            var source=settings.current();
            model.addAttribute("mode",source.mode());
            model.addAttribute("baseUrl",source.baseUrl());
            model.addAttribute("directory",source.directory());
            model.addAttribute("fromDatabase",source.saved());
            model.addAttribute("sourceConfigured",source.configured());
            model.addAttribute("provider",defaults.provider());
            model.addAttribute("tokenConfigured",defaults.token()!=null&&!defaults.token().isBlank());
        }
        return "settings";
    }

    @PostMapping("/settings/unlock")
    String unlock(@RequestParam(name="password",defaultValue="") String password,
                  @RequestParam(name="csrf",defaultValue="") String token,
                  HttpSession session,HttpServletRequest request,RedirectAttributes redirect){
        if(!validCsrf(session,token)||!adminConfigured())return notice(redirect,"管理者パスワードを設定して再度お試しください。",true);
        long now=Instant.now().getEpochSecond();
        if(session.getAttribute(RETRY) instanceof Long retry && retry>now)
            return notice(redirect,"少し待ってから再度お試しください。",true);
        if(!equal(adminPassword,password)){
            session.setAttribute(RETRY,now+5);
            return notice(redirect,"管理者パスワードが一致しません。",true);
        }
        request.changeSessionId();
        clearReset(session);
        session.removeAttribute(RETRY);
        session.setAttribute(UNLOCKED,now+900);
        session.removeAttribute(CSRF);
        return "redirect:/settings";
    }

    @PostMapping("/settings")
    String save(@RequestParam(name="mode",defaultValue="") String mode,
                @RequestParam(name="baseUrl",defaultValue="") String baseUrl,
                @RequestParam(name="directory",defaultValue="") String directory,
                @RequestParam(name="csrf",defaultValue="") String token,
                HttpSession session,RedirectAttributes redirect){
        if(!unlocked(session)||!validCsrf(session,token))return notice(redirect,"設定画面を再度解除してください。",true);
        try{
            if(!settings.save(mode,baseUrl,directory))return notice(redirect,"データ取得中のため保存できません。完了後に設定してください。",true);
            return notice(redirect,"取得元設定を保存しました。次回のデータ取得から適用されます。",false);
        }catch(IllegalArgumentException e){
            return notice(redirect,e.getMessage(),true);
        }
    }

    @PostMapping("/settings/reset")
    String reset(@RequestParam(name="csrf",defaultValue="") String token,HttpSession session,RedirectAttributes redirect){
        if(!unlocked(session)||!validCsrf(session,token))return notice(redirect,"設定画面を再度解除してください。",true);
        if(!settings.reset())return notice(redirect,"データ取得中のため変更できません。",true);
        return notice(redirect,"環境変数・application.properties の設定に戻しました。",false);
    }

    private static void clearReset(HttpSession session){
        session.removeAttribute(RESET_PLAN);session.removeAttribute(RESET_NONCE);session.removeAttribute(RESET_UNTIL);
    }
    @GetMapping("/settings/database-reset")
    String resetPreview(HttpSession session,HttpServletResponse response,Model model,RedirectAttributes redirect){
        response.setHeader("Cache-Control","no-store");
        if(!unlocked(session))return notice(redirect,"管理者設定を開いてください。",true);
        clearReset(session);
        try{
            var plan=databaseReset.preview();
            if(!databaseReset.allowed(plan.database()))return notice(redirect,"初期化対象DBが一致しません。設定を確認してください。",true);
            String nonce=UUID.randomUUID().toString();
            session.setAttribute(RESET_PLAN,plan);session.setAttribute(RESET_NONCE,nonce);
            session.setAttribute(RESET_UNTIL,Instant.now().getEpochSecond()+300);
            model.addAttribute("plan",plan);model.addAttribute("resetNonce",nonce);
            model.addAttribute("csrfToken",csrf(session));model.addAttribute("resetPhrase",RESET_PHRASE);
            return "database-reset";
        }catch(RuntimeException e){
            log.warn("Database reset preview failed",e);
            return notice(redirect,"初期化対象を確認できませんでした。DB接続・権限を確認してください。",true);
        }
    }
    @PostMapping("/settings/database-reset")
    String resetDatabase(@RequestParam(name="csrf",defaultValue="") String token,
                         @RequestParam(name="nonce",defaultValue="") String nonce,
                         @RequestParam(name="phrase",defaultValue="") String phrase,
                         @RequestParam(name="password",defaultValue="") String password,
                         @RequestParam(name="acknowledge",defaultValue="false") boolean acknowledge,
                         HttpSession session,RedirectAttributes redirect){
        if(!unlocked(session)||!validCsrf(session,token))return notice(redirect,"管理者設定を再度解除してください。",true);
        DatabaseResetService.Plan plan;
        // Consume confirmation exactly once, including concurrent/replayed submissions.
        synchronized(session){
            Object stored=session.getAttribute(RESET_PLAN);
            boolean valid=stored instanceof DatabaseResetService.Plan &&
                session.getAttribute(RESET_NONCE) instanceof String expected && equal(expected,nonce) &&
                session.getAttribute(RESET_UNTIL) instanceof Long until && until>Instant.now().getEpochSecond();
            if(!valid)return notice(redirect,"確認画面の有効期限が切れました。もう一度開いてください。",true);
            plan=(DatabaseResetService.Plan)stored;
            clearReset(session);
        }
        long now=Instant.now().getEpochSecond();
        if(session.getAttribute(RETRY) instanceof Long retry&&retry>now)return notice(redirect,"少し待ってから再度お試しください。",true);
        if(!equal(adminPassword,password)){
            session.setAttribute(RETRY,now+5);
            return notice(redirect,"管理者パスワードが一致しません。初期化は行っていません。",true);
        }
        if(!acknowledge||!RESET_PHRASE.equals(phrase))return notice(redirect,"確認文と同意チェックが必要です。初期化は行っていません。",true);
        try{
            var result=databaseReset.reset(plan);
            return switch(result.status()){
                case RESET -> notice(redirect,"DB初期化が完了しました（"+result.tables()+"テーブル、"+result.views()+"集計ビュー）。",false);
                case BUSY -> notice(redirect,"データ取得・集計中のため初期化できません。完了後に再実行してください。",true);
                case CHANGED -> notice(redirect,"初期化対象が変わりました。確認画面を開き直してください。",true);
                case WRONG_DATABASE -> notice(redirect,"対象DBが一致しないため初期化を中止しました。",true);
                case EMPTY -> notice(redirect,"初期化対象がありません。",false);
            };
        }catch(RuntimeException e){
            log.warn("Database reset failed",e);
            return notice(redirect,"初期化に失敗しました。処理はロールバックされます。DBの容量・権限・ロックを確認してください。",true);
        }
    }

    @PostMapping("/settings/lock")
    String lock(@RequestParam(name="csrf",defaultValue="") String token,HttpSession session){
        if(validCsrf(session,token)){session.removeAttribute(UNLOCKED);session.removeAttribute(CSRF);clearReset(session);}
        return "redirect:/settings";
    }
}
