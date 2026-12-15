package ai.mindconnect.ui.endpoint.quarkus;

import io.vertx.ext.web.RoutingContext;

import java.util.concurrent.Callable;

/**
 * Runs around the answering of one call, on the thread that answers it: the
 * place to bind what the application keeps per thread, a tenant or a
 * transaction, since an earlier Vert.x handler runs on another thread. The
 * call covers the dispatch and the writing of the answer, the opening of a
 * stream included. Declare one as a bean, or hand it to
 * {@link UiVertxMount.Builder#around}.
 *
 * <pre>{@code
 * @Produces UiCallInterceptor tenant(Tenants tenants) {
 *     return (http, call) -> tenants.callIn(http.request().getHeader("X-Tenant"), call);
 * }
 * }</pre>
 */
@FunctionalInterface
public interface UiCallInterceptor {

    void around(RoutingContext http, Callable<Void> call) throws Exception;
}
