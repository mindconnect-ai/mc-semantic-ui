package ai.mindconnect.ui.endpoint.quarkus;

import ai.mindconnect.ui.endpoint.UiRequest;
import io.vertx.ext.web.RoutingContext;

/**
 * Adds what only the host knows to every request before it is dispatched: a
 * user, a tenant, a namespace. Declare one as a bean, or hand it to
 * {@link UiVertxMount.Builder#customize}.
 *
 * <pre>{@code
 * @Produces UiRequestCustomizer tenant() {
 *     return (http, request) -> request.value("tenant", http.request().getHeader("X-Tenant"));
 * }
 * }</pre>
 */
@FunctionalInterface
public interface UiRequestCustomizer {

    void customize(RoutingContext http, UiRequest.Builder request);
}
