package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.stateful.push.InMemoryPushBus;
import ai.mindconnect.ui.stateful.push.PushBus;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import ai.mindconnect.ui.stateful.store.ViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The stateful views of an application as endpoints: a {@code GET} for each
 * view's route and the one {@code POST} every listener's trigger points at.
 * Mounted like any other endpoints, so the views run wherever a
 * {@link UiRouter} does — on Spring as a {@code UiEndpoints} bean, on the
 * JDK's server, or called directly:
 *
 * <pre>{@code
 * var views = new SuiViewEndpoint()
 *         .register(CounterPage::new)
 *         .register(() -> new ProductsPage(products));
 * var router = new UiRouter().add(views);
 * }</pre>
 *
 * <p>Two clients speak to it. The SPA asks for JSON and gets {@code UiPage} /
 * {@code UiPatch} bodies; with the state on the server the answer also names
 * the instance version in {@value #VERSION_HEADER}, for logs and tests — no
 * client reads it or sends it back.
 * A browser without JavaScript prefers HTML: the event is applied all the
 * same and answered with a navigation back to the instance (Post/Redirect/Get),
 * whose page the host renders; toasts from such an event wait in the store
 * for that page.
 *
 * <p>When the settings keep the state in the client, every answer carries it
 * as a signed packet in {@value #STATE_HEADER}, every page asks the SPA to send
 * it back ({@code UiPage.requestHeaders}), and nothing is stored. That needs
 * the SPA: a form post without the packet finds its page expired.
 *
 * <p>An instance belongs to the signed-in user, or, for a caller nobody signed
 * in, to a random token kept in the {@link ai.mindconnect.ui.endpoint.UiSession}.
 *
 * <p>A page whose render subscribes to topics opens a push stream at
 * {@code GET <base>/{instance}/push}, served to its owner only and for the
 * topics its render declared only; {@link #publish} tells those pages to fetch
 * themselves again.
 */
public final class SuiViewEndpoint implements UiEndpoints {

    /**
     * Response header naming the instance version after this call, with the
     * state on the server. Informational — for logs, tests, a proxy —: no
     * client sends it back, and concurrent events are kept apart by the
     * store's own version check, not by it.
     */
    public static final String VERSION_HEADER = "Sui-State-Version";
    /** Request and response header carrying the instance, when the client keeps the state. */
    public static final String STATE_HEADER = "Sui-View-State";

    private static final String OWNER_TOKEN = SuiViewEndpoint.class.getName() + ".owner";
    private static final System.Logger LOG = System.getLogger(SuiViewEndpoint.class.getName());
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SuiViewEngine engine;

    /** The defaults, an in-memory store, and a mapper with the modules on the classpath. */
    public SuiViewEndpoint() {
        this(SuiViewSettings.defaults(), new InMemoryViewStateStore(), new ObjectMapper().findAndRegisterModules());
    }

    /**
     * @param store  where instances live when the settings keep them on the server
     * @param mapper writes the pages; it must know the node types of the
     *               extensions the views use, as the host's mapper does
     * @throws IllegalStateException the client is to keep the state, and the settings have no key to sign it with
     */
    public SuiViewEndpoint(SuiViewSettings settings, ViewStateStore store, ObjectMapper mapper) {
        this(settings, store, new InMemoryPushBus(), mapper);
    }

    /** @param bus carries published topics to the open pages; the in-memory one reaches this node only */
    public SuiViewEndpoint(SuiViewSettings settings, ViewStateStore store, PushBus bus, ObjectMapper mapper) {
        this.engine = new SuiViewEngine(mapper, store, bus, settings, Clock.systemUTC());
    }

    /**
     * Adds a view: {@code factory} makes one for every call it answers, at the
     * route its class declares with {@link SuiRoute}. Register every view
     * before the router {@link UiRouter#add adds} this.
     */
    public SuiViewEndpoint register(Supplier<? extends SuiView<?>> factory) {
        engine.register(factory);
        return this;
    }

    /**
     * Tells every open page whose render subscribed to {@code topic} that what
     * it shows has changed; each fetches a fresh render. From any thread, in
     * any part of the application; returns at once.
     */
    public void publish(String topic) {
        engine.publish(topic);
    }

    /** The engine behind the endpoints — to {@link SuiViewEngine#discard} an instance on logout, say. */
    public SuiViewEngine engine() {
        return engine;
    }

    @Override
    public void register(UiRouter router) {
        router.handle(engine.settings().eventRoute(), this::event);
        router.handle(engine.settings().pushRoute(), this::push);
        for (String route : engine.routes()) router.handle(UiRoute.get(route), this::show);
    }

    // ── GET <route> ────────────────────────────────────────────────────────

    private UiResponse show(UiRequest request) {
        String route = request.route().path();
        String owner = ownerOf(request);
        String reference = engine.referenceInAddress(request);
        boolean html = request.prefersHtml();

        if (reference != null && !reference.isBlank()) {
            try {
                return page(engine.show(reference, owner, request));
            } catch (StatefulException.UnknownInstance gone) {
                // Expired, foreign or unknown: start over on this route.
                LOG.log(System.Logger.Level.DEBUG, "instance {0} not available, opening {1} afresh", reference, route);
            } catch (StatefulException.Stale stale) {
                return html ? UiResponse.navigate(addressOf(request))
                        : toast(UiToast.warn("The page changed while loading — please try again."));
            }
        }
        SuiViewEngine.PageResponse opened = engine.open(route, RouteParams.of(params(request)), owner, request);
        // A fresh instance may have an address of its own. The no-JS browser
        // must be sent there, or a reload would open yet another instance; the
        // SPA simply pushes it into the address bar from the page's `navigate`.
        String address = opened.page().getNavigate();
        return html && !address.equals(addressOf(request)) ? UiResponse.navigate(address) : page(opened);
    }

    // ── POST <base>/{instance}/{node}/{event} ──────────────────────────────

    private UiResponse event(UiRequest request) {
        String reference = engine.referenceInEvent(request);
        // For the log: the id in the URL, never the packet a client may have sent.
        String instance = request.path("instance");
        boolean html = request.prefersHtml();
        String owner = ownerOf(request);
        var delivery = html ? SuiViewEngine.ToastDelivery.DEFERRED : SuiViewEngine.ToastDelivery.INLINE;
        try {
            SuiViewEngine.Response response = engine.event(reference, request.path("node"), request.path("event"),
                    request.query("row"), payload(request), request.uploads(), owner, delivery, request);
            return switch (response) {
                case SuiViewEngine.RedirectResponse redirect -> UiResponse.navigate(redirect.url());
                case SuiViewEngine.PageResponse page -> html ? UiResponse.navigate(page.page().getNavigate()) : page(page);
                case SuiViewEngine.PatchResponse patch -> html ? UiResponse.navigate(backTo(request, reference))
                        : withHeaders(UiResponse.patch(patch.patch()), patch.headers());
            };
        } catch (StatefulException.UnknownInstance gone) {
            return expired(request, owner, html);
        } catch (StatefulException.Stale stale) {
            // The state is intact, so this is said in a toast the client shows, not an error it does not read.
            return html ? UiResponse.navigate(backTo(request, reference))
                    : toast(UiToast.warn("Somebody else changed this page at the same time — please reload."));
        } catch (StatefulException.UnboundEvent unbound) {
            LOG.log(System.Logger.Level.WARNING, "{0}: {1}", instance, unbound.getMessage());
            return html ? UiResponse.navigate(backTo(request, reference))
                    : UiResponse.invalid("That control is no longer on the page.");
        } catch (StatefulException.HandlerFailed failed) {
            LOG.log(System.Logger.Level.ERROR, "view handler failed on " + instance, failed.getCause());
            if (html) return UiResponse.navigate(backTo(request, reference));
            // The state is intact, and the client should show the message rather than a generic failure.
            return toast(UiToast.error(failed.getCause() != null && failed.getCause().getMessage() != null
                    ? failed.getCause().getMessage() : "The action failed."));
        }
    }

    // ── GET <base>/{instance}/push ─────────────────────────────────────────

    private UiResponse push(UiRequest request) {
        SuiViewEngine.PushPage page;
        try {
            page = engine.pushPage(request, ownerOf(request));
        } catch (StatefulException.UnknownInstance refused) {
            // Expired, foreign or forged look the same from outside.
            return UiResponse.notFound("No such page.");
        }
        return UiResponse.stream(page.channelId(), null, null, sink -> engine.connect(page, sink));
    }

    // ── answers ────────────────────────────────────────────────────────────

    private static UiResponse page(SuiViewEngine.PageResponse response) {
        return withHeaders(UiResponse.page(response.page()), response.headers());
    }

    private static UiResponse withHeaders(UiResponse response, Map<String, String> headers) {
        for (var header : headers.entrySet()) response = response.withHeader(header.getKey(), header.getValue());
        return response;
    }

    private static UiResponse toast(UiToast toast) {
        return UiResponse.patch(UiPatch.of().toast(toast));
    }

    /**
     * The instance is gone. The client cannot know that from a patch, so the
     * route the page came from (the {@code Referer} says which) is opened
     * again, with a word of explanation.
     */
    private UiResponse expired(UiRequest request, String owner, boolean html) {
        String route = refererRoute(request);
        if (route != null && engine.hasRoute(route)) {
            if (html) return UiResponse.navigate(route);
            SuiViewEngine.PageResponse opened = engine.open(route, RouteParams.empty(), owner, request);
            opened.page().toast(UiToast.warn("Your page had expired and was reloaded."));
            return page(opened);
        }
        return UiResponse.notFound("Your page has expired — please reload.");
    }

    private String backTo(UiRequest request, String reference) {
        String address = engine.addressOf(reference);
        if (address != null) return address;
        String referer = request.header("Referer");
        return referer != null ? referer : "/";
    }

    private static String refererRoute(UiRequest request) {
        String referer = request.header("Referer");
        if (referer == null) return null;
        try {
            String path = URI.create(referer).getPath();
            return path == null || path.isEmpty() ? null : path;
        } catch (IllegalArgumentException unreadable) {
            return null;
        }
    }

    // ── reading the call ───────────────────────────────────────────────────

    private static String ownerOf(UiRequest request) {
        String principal = request.user() != null ? request.user().getName() : null;
        if (principal != null && !principal.isBlank()) return Owners.of(principal, null);
        return Owners.of(null, request.session().get(OWNER_TOKEN, SuiViewEndpoint::newToken));
    }

    private static String newToken() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Where the call was addressed: its route and its query. */
    private static String addressOf(UiRequest request) {
        return request.route().path() + QueryStrings.format(RouteParams.of(request.queries()));
    }

    /** The query the view was opened with, less the instance parameter. */
    private Map<String, List<String>> params(UiRequest request) {
        var params = new LinkedHashMap<>(request.queries());
        params.remove(engine.settings().instanceParam());
        return params;
    }

    /**
     * The form values, whichever way they came: a JSON body from the SPA, a
     * form post from a no-JS browser, or the fields of an upload. Placeholders
     * the client substituted into the URL ({@code {page}}, {@code {state}}, …)
     * arrive in the query and join them.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> payload(UiRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        Map<String, Object> sent = request.body(Map.class);
        if (sent != null) payload.putAll(sent);
        request.queries().forEach((name, values) -> {
            if (!values.isEmpty()) payload.putIfAbsent(name, values.size() == 1 ? values.get(0) : List.copyOf(values));
        });
        // The row travels as UiEvent.rowId(), the verb override is the transport's.
        payload.remove("row");
        payload.remove("_method");
        return payload;
    }
}
