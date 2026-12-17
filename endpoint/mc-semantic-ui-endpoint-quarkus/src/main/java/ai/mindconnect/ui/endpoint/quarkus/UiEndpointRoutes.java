package ai.mindconnect.ui.endpoint.quarkus;

import ai.mindconnect.ui.assets.SuiAssetRegistry;
import ai.mindconnect.ui.endpoint.UiAppShell;
import ai.mindconnect.ui.endpoint.UiEndpointBinding;
import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiFilter;
import ai.mindconnect.ui.endpoint.UiRouter;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.vertx.ext.web.Router;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.spi.CDI;
import jakarta.inject.Singleton;

import org.jboss.logging.Logger;

import java.util.ServiceLoader;

/**
 * Mounts the application's UI endpoints on the HTTP router of Quarkus when
 * it is set up. Nothing to configure: having this jar on the classpath is
 * enough.
 *
 * <p>The router is the application's {@link UiRouter} bean when it declares
 * one. Otherwise one is made from the beans there are: the {@link UiAppShell},
 * every {@link UiFilter} around every call, every {@link UiEndpoints}, and
 * every bean of a class annotated {@code @UiEndpoint}, found through the
 * binding the annotation processor wrote for it. Quarkus removes a bean
 * nothing injects, and nothing injects an endpoint: annotate the class
 * {@code @Unremovable} as well.
 *
 * <p>Every {@link UiRequestCustomizer} and {@link UiCallInterceptor} bean
 * takes part. Bodies are read and answers written with the application's
 * {@link ObjectMapper} bean, where there is one; the asset registry is the
 * application's {@link SuiAssetRegistry} bean, else the one of the classpath.
 */
@Singleton
public class UiEndpointRoutes {

    private static final Logger LOG = Logger.getLogger(UiEndpointRoutes.class);

    void mount(@Observes Router http, Instance<UiRouter> router, Instance<UiAppShell> shell,
               Instance<UiFilter> filters, Instance<UiEndpoints> endpoints,
               Instance<UiRequestCustomizer> customizers, Instance<UiCallInterceptor> interceptors,
               Instance<ObjectMapper> mapper, Instance<SuiAssetRegistry> assets) {
        UiVertxMount.Builder mount = UiVertxMount.of(router.isResolvable() ? router.get()
                : routerOf(shell, filters, endpoints));
        if (mapper.isResolvable()) mount.mapper(mapper.get());
        mount.assets(assets.isResolvable() ? assets.get() : SuiAssetRegistry.fromClasspath());
        customizers.forEach(mount::customize);
        interceptors.forEach(mount::around);
        mount.mount(http);
    }

    private static UiRouter routerOf(Instance<UiAppShell> shell, Instance<UiFilter> filters,
                                     Instance<UiEndpoints> endpoints) {
        var router = new UiRouter();
        if (shell.isResolvable()) router.shell(shell.get());
        filters.forEach(router::filter);
        endpoints.forEach(router::add);
        for (UiEndpointBinding<?> binding : ServiceLoader.load(UiEndpointBinding.class)) {
            bind(router, binding);
        }
        return router;
    }

    /**
     * Looked up by type rather than injected as {@code Instance<Object>}: an injection point that
     * matches every bean would keep Quarkus from removing any unused bean of the application.
     */
    private static <T> void bind(UiRouter router, UiEndpointBinding<T> binding) {
        var found = CDI.current().select(binding.type());
        if (found.isUnsatisfied()) {
            LOG.warnf("No bean of %s, so its routes are not served. Quarkus removes a bean nothing injects:"
                    + " annotate the class @Unremovable.", binding.type().getName());
        }
        found.forEach(bean -> router.add(binding.endpoints(bean)));
    }
}
