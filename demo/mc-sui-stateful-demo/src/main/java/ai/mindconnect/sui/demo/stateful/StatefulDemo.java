package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.ssr.SuiHtmlDocument;
import ai.mindconnect.ui.ssr.SuiServerRenderer;
import ai.mindconnect.ui.stateful.SuiViewEndpoint;
import ai.mindconnect.ui.stateful.SuiViewSettings;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Duration;

/**
 * The product admin of the shop demo, written as stateful views and served by
 * the JDK's own HTTP server: no web framework. See README.md.
 *
 * <p>A browser gets every page as server-rendered HTML; a {@code sui-mode=spa}
 * cookie adds the SPA bootstrap script to it, so the same views run as a
 * no-JS site or as a live SPA.
 *
 * <p>Arguments: {@code [port] [server|client]} — where the views keep their
 * state. {@code client} signs it with a key made at start, so a restart
 * starts every open page over; it needs the SPA.
 */
public final class StatefulDemo {

    static final String MODE_COOKIE = "sui-mode";
    static final String SPA = "spa";

    static final UiRoute HOME = UiRoute.get("/");
    /** {@code GET /mode?mode=spa|ssr} sets the cookie and sends the browser back. */
    static final UiRoute MODE = UiRoute.get("/mode");

    private static final SuiHtmlDocument.Options SSR_PAGE = SuiHtmlDocument.Options.defaults();
    private static final SuiHtmlDocument.Options SPA_PAGE = new SuiHtmlDocument.Options(null, "/spa/spa-bootstrap.js", null);

    private StatefulDemo() {
    }

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 9094;
        var location = args.length > 1 ? StateLocation.valueOf(args[1].toUpperCase()) : StateLocation.SERVER;
        var settings = SuiViewSettings.defaults().withMaxInstancesPerOwner(20).withStateLocation(location);
        if (location == StateLocation.CLIENT) settings = settings.withClientStateKey(randomKey());
        var products = new ProductRepository();
        var views = new SuiViewEndpoint(settings, new InMemoryViewStateStore(), new ObjectMapper().findAndRegisterModules())
                .register(CounterView::new)
                .register(SupplierView::new)
                .register(() -> new ProductsView(products));
        products.onChange(() -> views.publish(ProductsView.TOPIC));
        var document = new SuiHtmlDocument(new SuiServerRenderer());
        var router = new UiRouter()
                .add(views)
                .handle(HOME, request -> UiResponse.navigate("/products"))
                .handle(MODE, StatefulDemo::mode)
                .shell((request, page) -> UiResponse.html(document.render(page, isSpa(request) ? SPA_PAGE : SSR_PAGE)));

        try (var server = UiHttpServer.on(router).port(port).start()) {
            System.out.println("stateful demo on http://localhost:" + server.port() + ", state kept on the "
                    + location.name().toLowerCase());
            Thread.currentThread().join();
        }
    }

    private static byte[] randomKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

    /** Whether the caller runs the SPA; {@code null} — a view driven without a call — is not. */
    static boolean isSpa(UiRequest request) {
        return request != null && SPA.equals(request.cookie(MODE_COOKIE));
    }

    private static UiResponse mode(UiRequest request) {
        boolean spa = SPA.equals(request.query("mode"));
        String back = request.header("Referer");
        // Readable by scripts: the SPA's "Switch to SSR" drops it itself before reloading.
        var cookie = UiResponse.Cookie.of(MODE_COOKIE, spa ? SPA : "").withHttpOnly(false)
                .withMaxAge(spa ? Duration.ofDays(30) : Duration.ZERO);
        return UiResponse.navigate(back != null && !back.isBlank() ? back : "/products").withCookie(cookie);
    }
}
