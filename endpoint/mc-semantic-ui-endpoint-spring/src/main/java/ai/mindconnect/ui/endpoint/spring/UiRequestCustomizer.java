package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiRequest;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Adds what only the host knows to every request before it is dispatched: a
 * richer user, a tenant, a namespace. Declare one as a bean.
 *
 * <pre>{@code
 * @Bean UiRequestCustomizer namespace() {
 *     return (http, request) -> request.value("namespace", http.getAttribute("namespace"));
 * }
 * }</pre>
 */
@FunctionalInterface
public interface UiRequestCustomizer {

    void customize(HttpServletRequest http, UiRequest.Builder request);
}
