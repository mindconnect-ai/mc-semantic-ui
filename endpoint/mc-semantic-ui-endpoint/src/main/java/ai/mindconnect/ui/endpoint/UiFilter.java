package ai.mindconnect.ui.endpoint;

/**
 * Runs around every call: before it, after it, or instead of it.
 *
 * <pre>{@code
 * router.filter((request, next) -> {
 *     if (request.user() == null) return UiResponse.forbidden();   // instead
 *     var response = next.handle(request);                         // before / after
 *     return response instanceof UiResponse.Page p ? UiResponse.page(layout.wrap(p.page())) : response;
 * });
 * }</pre>
 *
 * <p>The answer a filter gets from {@code next} never carries
 * {@link UiResponse#withHeader headers}: the router holds them back and puts
 * them around what the filter returns, so a page with an {@code ETag} is
 * still a {@code Page} here, and the layout keeps the {@code ETag}. Headers
 * the filter adds itself win over those.
 *
 * <p>A filter that binds something for the duration of the call (a scope, a
 * thread-local) covers the handler only. A stream's events are sent later,
 * from the application's own threads, so whatever the producer needs it must
 * take with it when the stream is opened.
 */
@FunctionalInterface
public interface UiFilter {

    UiResponse filter(UiRequest request, UiHandler next) throws Exception;

    /**
     * {@code filter}, around the calls to some routes only; the others go
     * straight on. For a filter that is added to the whole router — as every
     * filter bean is — but belongs to one part of it:
     * {@code UiFilter.only(route -> route.path().startsWith("/admin/"), layout)}.
     */
    static UiFilter only(java.util.function.Predicate<UiRoute> routes, UiFilter filter) {
        return (request, next) -> routes.test(request.route()) ? filter.filter(request, next) : next.handle(request);
    }
}
