package ai.mindconnect.ui.endpoint;

/**
 * A group of endpoints that belong together, typically one screen or one
 * resource. It declares its routes as constants, so that components can build
 * triggers from them, and says here which method answers which.
 *
 * <pre>{@code
 * public final class AgentEndpoints implements UiEndpoints {
 *     public static final UiRoute DETAIL = UiRoute.get("/agents/{name}");
 *     public static final UiRoute DELETE = UiRoute.delete("/agents/{name}");
 *
 *     public void register(UiRouter router) {
 *         router.handle(DETAIL, r -> UiResponse.page(pages.detail(r.path("name"))));
 *         router.handle(DELETE, r -> UiResponse.patch(pages.delete(r.path("name"))));
 *     }
 * }
 * // in a component:  UiAction.danger("delete", "Delete").onClick(AgentEndpoints.DELETE.trigger(name))
 * }</pre>
 */
@FunctionalInterface
public interface UiEndpoints {

    void register(UiRouter router);
}
