package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiFilter;
import ai.mindconnect.ui.endpoint.UiRouter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Collects every {@link UiEndpoints} and {@link UiFilter} bean into one
 * {@link UiRouter}, lets every {@link UiRouterCustomizer} bean finish it — to
 * map exceptions, say — and mounts it on Spring MVC. An application that
 * wants to build the router entirely by itself declares its own
 * {@code UiRouter} bean and this one steps aside.
 */
@AutoConfiguration
@ConditionalOnClass(RouterFunction.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class UiEndpointAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public UiRouter uiRouter(ObjectProvider<UiFilter> filters, ObjectProvider<UiEndpoints> endpoints,
                             ObjectProvider<UiRouterCustomizer> customizers) {
        var router = new UiRouter();
        filters.orderedStream().forEach(router::filter);
        endpoints.orderedStream().forEach(router::add);
        customizers.orderedStream().forEach(customizer -> customizer.customize(router));
        return router;
    }

    @Bean
    public RouterFunction<ServerResponse> uiEndpointRouterFunction(
            UiRouter router, ObjectProvider<UiRequestCustomizer> customizers) {
        return UiEndpointRouterFunction.of(router, customizers.orderedStream().toList());
    }
}
