package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiAppShell;
import ai.mindconnect.ui.endpoint.UiEndpointBinding;
import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiFilter;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.util.ClassUtils;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.ServiceLoader;

/**
 * Collects every {@link UiEndpoints} and {@link UiFilter} bean and every bean
 * of a class annotated with {@code @UiEndpoint} into one {@link UiRouter} — a
 * {@link UiEndpointFilter} bean goes around the classes it picks —, answers
 * a browser loading a page with the {@link UiAppShell} bean where there is
 * one, lets every {@link UiRouterCustomizer} bean finish it — to
 * map exceptions, say — and mounts it on Spring MVC. An application that
 * wants to build the router entirely by itself declares its own
 * {@code UiRouter} bean and this one steps aside.
 */
@AutoConfiguration
@ConditionalOnClass(RouterFunction.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class UiEndpointAutoConfiguration {

    private static final Log LOG = LogFactory.getLog(UiEndpointAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public UiRouter uiRouter(ObjectProvider<UiFilter> filters, ObjectProvider<UiEndpoints> endpoints,
                             ObjectProvider<UiRouterCustomizer> customizers,
                             ObjectProvider<UiEndpointFilter> groupFilters, ObjectProvider<UiAppShell> shell,
                             ListableBeanFactory beans) {
        var router = new UiRouter();
        shell.ifAvailable(router::shell);
        filters.orderedStream().forEach(router::filter);
        endpoints.orderedStream().forEach(router::add);
        for (UiEndpointBinding<?> binding : ServiceLoader.load(UiEndpointBinding.class, ClassUtils.getDefaultClassLoader())) {
            bind(router, binding, beans, groupFilters.orderedStream().toList());
        }
        customizers.orderedStream().forEach(customizer -> customizer.customize(router));
        return router;
    }

    /** Adds the routes of every bean of one {@code @UiEndpoint} class. */
    private static <T> void bind(UiRouter router, UiEndpointBinding<T> binding, ListableBeanFactory beans,
                                 List<UiEndpointFilter> groupFilters) {
        UiFilter[] around = groupFilters.stream().filter(group -> group.appliesTo(binding.type()))
                .map(UiEndpointFilter::filter).toArray(UiFilter[]::new);
        beans.getBeanProvider(binding.type()).orderedStream()
                .forEach(bean -> router.add(binding.endpoints(bean), around));
    }

    @Bean
    public RouterFunction<ServerResponse> uiEndpointRouterFunction(
            UiRouter router, ObjectProvider<UiRequestCustomizer> customizers, ObjectProvider<ObjectMapper> mapper) {
        return UiEndpointRouterFunction.of(router, customizers.orderedStream().toList(), mapper.getIfUnique());
    }

    /** Answers an upload above the multipart limit on a route of the router through the router. */
    @Bean
    public HandlerExceptionResolver uiEndpointUploadLimit(
            UiRouter router, ObjectProvider<UiRequestCustomizer> customizers, ObjectProvider<ObjectMapper> mapper,
            ObjectProvider<RequestMappingHandlerAdapter> adapters) {
        return UiEndpointRouterFunction.uploadLimit(router, customizers.orderedStream().toList(), mapper.getIfUnique(),
                () -> adapters.getObject().getMessageConverters());
    }

    /** Answers a browser that loads a page an annotated controller serves with the {@link UiAppShell}, if there is one. */
    @Bean
    public UiAppShellAdvice uiAppShellAdvice(ObjectProvider<UiAppShell> shell, ObjectProvider<UiRequestCustomizer> customizers,
                                             ObjectProvider<ObjectMapper> mapper,
                                             ObjectProvider<RequestMappingHandlerAdapter> adapters) {
        return new UiAppShellAdvice(shell::getIfAvailable, customizers.orderedStream().toList(), mapper.getIfUnique(),
                () -> adapters.getObject().getMessageConverters());
    }

    /**
     * Says at start-up which controller methods a UI endpoint has taken the
     * place of. A router function is asked before the annotated controllers,
     * so a route that both answer goes to the endpoint without a word —
     * wanted while a screen moves over, a surprise otherwise.
     */
    @Bean
    public SmartInitializingSingleton uiEndpointShadowCheck(UiRouter router,
                                                            ObjectProvider<RequestMappingHandlerMapping> mappings) {
        return () -> shadowed(router, mappings.stream().toList()).forEach(LOG::warn);
    }

    /** One line for each controller method that answers the verb and path of a UI endpoint. */
    static List<String> shadowed(UiRouter router, List<RequestMappingHandlerMapping> mappings) {
        var endpoints = new HashSet<String>();
        for (UiRoute route : router.routes()) endpoints.add(route.method() + " " + shape(route.path()));
        var found = new ArrayList<String>();
        for (RequestMappingHandlerMapping mapping : mappings) {
            mapping.getHandlerMethods().forEach((info, method) -> {
                var verbs = info.getMethodsCondition().getMethods().stream().map(Enum::name).toList();
                if (verbs.isEmpty()) verbs = List.of("GET", "POST", "PUT", "DELETE");
                for (String pattern : info.getPatternValues()) {
                    for (String verb : verbs) {
                        if (endpoints.contains(verb + " " + shape(pattern))) {
                            found.add(verb + " " + pattern + " is answered by a UI endpoint and by "
                                    + method.getBeanType().getSimpleName() + "#" + method.getMethod().getName()
                                    + "; the endpoint is asked first, the controller method is never called");
                        }
                    }
                }
            });
        }
        return found;
    }

    /**
     * A path with the names of its values and a trailing slash taken out, so
     * that {@code /a/{id}}, {@code /a/{name}} and {@code /a/{id}/} are the same.
     */
    private static String shape(String path) {
        String shape = path.replaceAll("\\{[^/}]*}", "{}");
        return shape.length() > 1 && shape.endsWith("/") ? shape.substring(0, shape.length() - 1) : shape;
    }
}
