package ai.mindconnect.ui.endpoint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Knows which handler answers which route, and calls it: a {@link UiRequest}
 * in, a {@link UiResponse} out, with no HTTP in between.
 *
 * <p>An adapter mounts {@link #routes()} on its host and calls
 * {@link #dispatch} for each call that comes in. A rich client or a test
 * calls {@link #dispatch} directly.
 *
 * <pre>{@code
 * var router = new UiRouter()
 *         .add(new AgentEndpoints(pages))
 *         .filter(new LayoutFilter(layout))
 *         .onError(NoSuchElementException.class, e -> UiResponse.notFound());
 * }</pre>
 *
 * <p>Set it up first, then use it: registering is not meant to happen while
 * calls are being dispatched.
 */
public final class UiRouter {

    private final Map<String, Entry> handlers = new LinkedHashMap<>();
    private final List<UiFilter> filters = new ArrayList<>();
    private final Map<Class<?>, Function<Exception, UiResponse>> errors = new LinkedHashMap<>();

    private UiAppShell shell;

    /** The filters of the group that is registering its routes right now. */
    private List<UiFilter> group = List.of();

    private record Entry(UiRoute route, UiHandler handler, List<UiFilter> filters) {
    }

    /** Lets {@code endpoints} register its routes. */
    public UiRouter add(UiEndpoints endpoints) {
        endpoints.register(this);
        return this;
    }

    /**
     * Lets {@code endpoints} register its routes, with filters that run
     * around the calls to these routes only — a layout that wraps one
     * application's pages and not its neighbour's. They run inside the
     * filters of {@link #filter}, the first outermost.
     */
    public UiRouter add(UiEndpoints endpoints, UiFilter... around) {
        List<UiFilter> outer = group;
        var inner = new ArrayList<>(outer);
        inner.addAll(List.of(around));
        group = List.copyOf(inner);
        try {
            endpoints.register(this);
        } finally {
            group = outer;
        }
        return this;
    }

    /**
     * Answers {@code route} with {@code handler}. A verb and path can be
     * answered once only; {@code /agents} and {@code /agents/} are one path.
     */
    public UiRouter handle(UiRoute route, UiHandler handler) {
        if (handlers.putIfAbsent(key(route), new Entry(route, handler, group)) != null) {
            throw new IllegalStateException(route.method() + " " + route.path() + " is already handled");
        }
        return this;
    }

    /** Runs {@code filter} around every call. Filters run in the order they were added, the first outermost. */
    public UiRouter filter(UiFilter filter) {
        filters.add(filter);
        return this;
    }

    /**
     * Answers a browser that loads the address of a page with the
     * application's shell instead of the page; see {@link UiAppShell}.
     */
    public UiRouter shell(UiAppShell shell) {
        this.shell = shell;
        return this;
    }

    /**
     * Turns an exception of {@code type}, thrown by a handler or a filter,
     * into a response. The closest type wins; an exception nobody maps is
     * thrown on to the caller — except a request that could not be read
     * ({@link UiRequest.InvalidException}), which is answered with
     * {@link UiResponse#invalid}, and one whose body was too large to be read
     * ({@link UiRequest.TooLargeException}), answered with
     * {@link UiResponse#tooLarge}.
     */
    @SuppressWarnings("unchecked")
    public <X extends Exception> UiRouter onError(Class<X> type, Function<? super X, UiResponse> mapping) {
        errors.put(type, e -> mapping.apply((X) e));
        return this;
    }

    /** Every route that is handled, in the order they were registered. */
    public List<UiRoute> routes() {
        return handlers.values().stream().map(Entry::route).toList();
    }

    /**
     * The request for a call to {@code method} and {@code path}, with the
     * route and its path values filled in; empty when no route matches. A
     * route with fewer values in its path wins, so {@code /agents/new} is
     * found before {@code /agents/{name}}. A trailing slash makes no
     * difference: {@code /agents/} finds {@code /agents}.
     *
     * <p>For transports that have no router of their own.
     *
     * @param path the path alone, without a query string
     */
    public Optional<UiRequest.Builder> find(String method, String path) {
        UiRoute best = null;
        Map<String, String> bestValues = null;
        for (Entry entry : handlers.values()) {
            UiRoute route = entry.route();
            if (!route.method().equalsIgnoreCase(method)) continue;
            Map<String, String> values = route.match(path);
            if (values != null && (bestValues == null || values.size() < bestValues.size())) {
                best = route;
                bestValues = values;
            }
        }
        return best == null ? Optional.empty() : Optional.of(UiRequest.of(best).path(bestValues));
    }

    /**
     * Answers {@code request}: through the filters, to the handler of its
     * route, and back. A route nobody handles is answered with
     * {@link UiResponse#notFound()}. A filter sees the handler's answer
     * without its {@link UiResponse.WithHeaders headers}; they come back
     * here, around what the filters answered. A page that a browser loads is
     * answered by the {@link #shell} instead, where there is one.
     *
     * @throws Exception whatever a handler or filter threw and {@link #onError} does not map
     */
    public UiResponse dispatch(UiRequest request) throws Exception {
        Entry entry = handlers.get(key(request.route()));
        UiHandler chain = entry == null ? r -> UiResponse.notFound() : entry.handler();
        var around = new ArrayList<>(filters);
        if (entry != null) around.addAll(entry.filters());
        for (int i = around.size() - 1; i >= 0; i--) {
            chain = withoutHeaders(around.get(i), chain);
        }
        try {
            UiResponse answer = chain.handle(request);
            if (shell != null && "GET".equals(request.route().method()) && request.prefersHtml()) {
                UiResponse shown = answer instanceof UiResponse.WithHeaders with ? with.response() : answer;
                if (shown instanceof UiResponse.Page page) return shell.answer(request, page.page());
            }
            return answer;
        } catch (Exception e) {
            for (Class<?> type = e.getClass(); type != null; type = type.getSuperclass()) {
                var mapping = errors.get(type);
                if (mapping != null) return mapping.apply(e);
            }
            // A request that cannot be read is the caller's mistake, not a failure of the server.
            if (e instanceof UiRequest.InvalidException invalid) return UiResponse.invalid(invalid.getMessage());
            if (e instanceof UiRequest.TooLargeException tooLarge) return UiResponse.tooLarge(tooLarge.getMessage());
            throw e;
        }
    }

    /**
     * {@code filter} around {@code next}, seeing the answer without its
     * headers: {@code instanceof UiResponse.Page} finds every page, and the
     * headers go back around whatever the filter answers, its own winning.
     */
    private static UiHandler withoutHeaders(UiFilter filter, UiHandler next) {
        return request -> {
            var kept = new UiResponse.WithHeaders[1];
            UiResponse answer = filter.filter(request, r -> {
                UiResponse response = next.handle(r);
                if (!(response instanceof UiResponse.WithHeaders with)) return response;
                kept[0] = with;
                return with.response();
            });
            if (kept[0] == null) return answer;
            if (!(answer instanceof UiResponse.WithHeaders own)) {
                return new UiResponse.WithHeaders(answer, kept[0].headers(), kept[0].cookies(), kept[0].cacheFor());
            }
            var underneath = new UiResponse.WithHeaders(own.response(), kept[0].headers(), kept[0].cookies(),
                    kept[0].cacheFor());
            return new UiResponse.WithHeaders(underneath, own.headers(), own.cookies(), own.cacheFor());
        };
    }

    private static String key(UiRoute route) {
        return route.method() + " " + route.path();
    }
}
