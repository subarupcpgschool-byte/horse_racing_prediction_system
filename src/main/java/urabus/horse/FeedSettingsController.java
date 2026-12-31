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
    private final FeedSettingsService settings;
    private final SyncSettings defaults;
    private final String adminPassword;

    FeedSettingsController(FeedSettingsService settings,SyncSettings defaults,
                           @Value("${racing.settings.admin-password:}") String adminPassword){
        this.settings=settings;this.defaults=defaults;this.adminPassword=adminPassword;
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

    @PostMapping("/settings/lock")
    String lock(@RequestParam(name="csrf",defaultValue="") String token,HttpSession session){
        if(validCsrf(session,token)){session.removeAttribute(UNLOCKED);session.removeAttribute(CSRF);}
        return "redirect:/settings";
    }
}
