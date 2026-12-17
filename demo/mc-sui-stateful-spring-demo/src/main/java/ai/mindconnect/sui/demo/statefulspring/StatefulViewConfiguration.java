package ai.mindconnect.sui.demo.statefulspring;

import ai.mindconnect.ui.endpoint.UiAppShell;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.ssr.SuiHtmlDocument;
import ai.mindconnect.ui.ssr.SuiServerRenderer;
import ai.mindconnect.ui.stateful.SuiViewEndpoint;
import ai.mindconnect.ui.stateful.SuiViewSettings;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import ai.mindconnect.ui.stateful.store.ViewStateStore;
import ai.mindconnect.ui.stateful.validation.BeanValidation;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Base64;

/**
 * Every piece of wiring the stateful views need under Spring Boot, one bean
 * each. mc-semantic-ui-endpoint-spring mounts any {@code UiEndpoints} bean by
 * itself, so the view endpoint needs no controller and no router of its own.
 */
@Configuration
@EnableConfigurationProperties(StatefulViewConfiguration.ViewProperties.class)
public class StatefulViewConfiguration {

    /** {@code demo.views.*} in application.yaml: where the state lives, the client key, the idle timeout. */
    @ConfigurationProperties("demo.views")
    public record ViewProperties(@DefaultValue("SERVER") StateLocation stateLocation,
                                 String clientStateKey,
                                 @DefaultValue("30m") Duration idleTimeout) {
    }

    /** The framework's settings record, built from the bound properties; a client key is Base64 of ≥ 32 bytes. */
    @Bean
    SuiViewSettings suiViewSettings(ViewProperties properties) {
        var settings = SuiViewSettings.defaults()
                .withStateLocation(properties.stateLocation())
                .withIdleTimeout(properties.idleTimeout());
        if (properties.clientStateKey() != null && !properties.clientStateKey().isBlank()) {
            settings = settings.withClientStateKey(Base64.getDecoder().decode(properties.clientStateKey()));
        }
        return settings;
    }

    /** Where instances live with the state on the server; in memory is one node and lost on restart. */
    @Bean
    ViewStateStore viewStateStore() {
        return new InMemoryViewStateStore();
    }

    /** Bean Validation through Spring's own validator, so the annotations are checked as everywhere else in the app. */
    @Bean
    BeanValidation beanValidation(Validator validator) {
        return BeanValidation.of(validator);
    }

    /** The views as one UiEndpoints bean; each factory closes over the Spring beans its page needs. */
    @Bean
    SuiViewEndpoint suiViewEndpoint(SuiViewSettings settings, ViewStateStore store, ObjectMapper mapper,
                                    CustomerService customers, BeanValidation beanValidation, ChatService chat) {
        return new SuiViewEndpoint(settings, store, mapper)
                .register(HomePage::new)
                .register(() -> new CustomerPage(customers, beanValidation))
                .register(() -> new ChatPage(chat));
    }

    /** Push: a saved customer, announced as a Spring event, tells every open customer page. */
    @Bean
    ApplicationListener<PayloadApplicationEvent<CustomerChangedEvent>> pushCustomerChanges(SuiViewEndpoint views) {
        return ApplicationListener.forPayload(changed -> views.publish(CustomerPage.CUSTOMERS));
    }

    /** Push: a posted chat message, announced as a Spring event, tells every open chat page. */
    @Bean
    ApplicationListener<PayloadApplicationEvent<ChatMessagePostedEvent>> pushChatMessages(SuiViewEndpoint views) {
        return ApplicationListener.forPayload(posted -> views.publish(ChatPage.MESSAGES));
    }

    /** A browser loading a page gets it server-rendered plus the SPA, which push and the client state need. */
    @Bean
    UiAppShell spaShell(SuiServerRenderer renderer) {
        var document = new SuiHtmlDocument(renderer);
        var withSpa = new SuiHtmlDocument.Options(null, "/spa/spa-bootstrap.js", null);
        return (request, page) -> UiResponse.html(document.render(page, withSpa));
    }
}
