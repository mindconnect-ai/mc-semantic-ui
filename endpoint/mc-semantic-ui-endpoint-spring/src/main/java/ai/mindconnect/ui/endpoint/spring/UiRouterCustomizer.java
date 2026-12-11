package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiRouter;

/**
 * Finishes the router the auto-configuration builds, after the endpoints and
 * filters are in: the place to map exceptions without giving up the
 * collecting of beans. Declare one as a bean.
 *
 * <pre>{@code
 * @Bean UiRouterCustomizer errors() {
 *     return router -> router.onError(NoSuchElementException.class, e -> UiResponse.notFound());
 * }
 * }</pre>
 */
@FunctionalInterface
public interface UiRouterCustomizer {

    void customize(UiRouter router);
}
