package io.openbenchhub.controlled;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
@Component
public class ControlledDispatcher {
    private final boolean enabled;private final ControlledService service;private final ProviderClient provider;
    public ControlledDispatcher(ControlledService service,ProviderClient provider,@org.springframework.beans.factory.annotation.Value("${app.dispatcher.enabled:true}") boolean enabled){this.enabled=enabled;this.service=service;this.provider=provider;}
    @Scheduled(fixedDelay=3000) public void tick(){
        if(!enabled)return;service.recover();var work=service.claim();if(work==null)return;long started=System.nanoTime();
        try{String prompt=service.prompt(work);long input=provider.count(work.model().modelKey(),prompt);service.reserve(work,input);var output=provider.generate(work.model().modelKey(),prompt,work.harness().configuration().maxOutputTokens());service.success(work,output,(System.nanoTime()-started)/1000000000);}
        catch(ProviderClient.Failure ex){service.failure(work,ex.code);}catch(Exception ex){service.failure(work,"PROCESSING_ERROR");}
    }
}
