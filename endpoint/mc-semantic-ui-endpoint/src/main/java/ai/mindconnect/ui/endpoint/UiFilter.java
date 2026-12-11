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
 * <p>A filter that binds something for the duration of the call (a scope, a
 * thread-local) covers the handler only. A stream's events are sent later,
 * from the application's own threads, so whatever the producer needs it must
 * take with it when the stream is opened.
 */
@FunctionalInterface
public interface UiFilter {

    UiResponse filter(UiRequest request, UiHandler next) throws Exception;
}
