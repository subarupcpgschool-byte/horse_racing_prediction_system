package urabus.horse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseResetControllerTest {
    private static final String PASSWORD="test-password-12345";
    private final DatabaseResetService service=mock(DatabaseResetService.class);
    private final FeedSettingsController controller=new FeedSettingsController(mock(FeedSettingsService.class),
        mock(SyncSettings.class),service,PASSWORD);
    private final HttpSession session=mock(HttpSession.class);
    private final HttpServletResponse response=mock(HttpServletResponse.class);
    private final RedirectAttributes redirect=mock(RedirectAttributes.class);
    private final HashMap<String,Object> attributes=new HashMap<>();
    private final DatabaseResetService.Plan plan=new DatabaseResetService.Plan("horses_db",
        List.of(new DatabaseResetService.Relation(1,"racing_app","horses","r")),List.of());

    DatabaseResetControllerTest(){
        when(session.getAttribute(anyString())).thenAnswer(c->attributes.get(c.getArgument(0)));
        doAnswer(c->{attributes.put(c.getArgument(0),c.getArgument(1));return null;}).when(session).setAttribute(anyString(),any());
        doAnswer(c->{attributes.remove(c.getArgument(0));return null;}).when(session).removeAttribute(anyString());
        when(service.preview()).thenReturn(plan);
        when(service.allowed("horses_db")).thenReturn(true);
        when(service.reset(plan)).thenReturn(new DatabaseResetService.Result(DatabaseResetService.Status.RESET,1,0));
    }
    private ExtendedModelMap unlockAndPreview(){
        var initial=new ExtendedModelMap();
        controller.view(session,response,initial);
        controller.unlock(PASSWORD,(String)initial.get("csrfToken"),session,mock(HttpServletRequest.class),redirect);
        var model=new ExtendedModelMap();
        assertEquals("database-reset",controller.resetPreview(session,response,model,redirect));
        return model;
    }
    @Test void unauthenticatedPostCannotReset(){
        controller.resetDatabase("fake","fake","全データ初期化",PASSWORD,true,session,redirect);
        verify(service,never()).reset(any());
    }
    @Test void confirmationCannotBeReplayed(){
        var model=unlockAndPreview();
        String csrf=(String)model.get("csrfToken"),nonce=(String)model.get("resetNonce");
        controller.resetDatabase(csrf,nonce,"全データ初期化",PASSWORD,true,session,redirect);
        controller.resetDatabase(csrf,nonce,"全データ初期化",PASSWORD,true,session,redirect);
        verify(service,times(1)).reset(plan);
    }
    @Test void invalidPhraseOrPasswordOrCsrfCannotReset(){
        var model=unlockAndPreview();
        controller.resetDatabase("wrong",(String)model.get("resetNonce"),"全データ初期化",PASSWORD,true,session,redirect);
        controller.resetDatabase((String)model.get("csrfToken"),(String)model.get("resetNonce"),"wrong",PASSWORD,true,session,redirect);
        verify(service,never()).reset(any());
    }
    @Test void missingAcknowledgementCannotReset(){
        var model=unlockAndPreview();
        controller.resetDatabase((String)model.get("csrfToken"),(String)model.get("resetNonce"),"全データ初期化",PASSWORD,false,session,redirect);
        verify(service,never()).reset(any());
    }
    @Test void wrongPasswordCannotReset(){
        var model=unlockAndPreview();
        controller.resetDatabase((String)model.get("csrfToken"),(String)model.get("resetNonce"),"全データ初期化","wrong",true,session,redirect);
        verify(service,never()).reset(any());
    }
}
