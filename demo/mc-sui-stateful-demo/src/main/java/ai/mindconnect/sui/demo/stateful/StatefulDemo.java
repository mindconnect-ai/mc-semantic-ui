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
import ai.mindconnect.ui.stateful.postgres.PostgresViewStateStore;
import ai.mindconnect.ui.stateful.store.FileViewStateStore;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import ai.mindconnect.ui.stateful.store.ViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import org.postgresql.ds.PGSimpleDataSource;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

/**
 * The product admin of the shop demo, written as stateful views and served by
 * the JDK's own HTTP server: no web framework. See README.md.
 *
 * <p>A browser gets every page as server-rendered HTML; a {@code sui-mode=spa}
 * cookie adds the SPA bootstrap script to it, so the same views run as a
 * no-JS site or as a live SPA.
 *
 * <p>Arguments: {@code [port] [server|client] [store]} — where the views keep
 * their state. {@code client} signs it with a key made at start, so a restart
 * starts every open page over; it needs the SPA. With {@code server} the store
 * is {@code memory} (the default), {@code file <dir>} or
 * {@code postgres <jdbcUrl> <user> <password>}; the last two survive a restart.
 */
public final class StatefulDemo {

    static final String MODE_COOKIE = "sui-mode";
    static final String SPA = "spa";
    static final String BROWSER_COOKIE = "sui-demo-browser";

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
        String storeName = args.length > 2 ? args[2] : "memory";
        ViewStateStore store = switch (storeName) {
            case "memory" -> new InMemoryViewStateStore();
            case "file" -> new FileViewStateStore(Path.of(args[3]));
            case "postgres" -> postgresStore(args[3], args[4], args[5]);
            default -> throw new IllegalArgumentException("store: memory, file <dir> or postgres <jdbcUrl> <user> <password>");
        };
        var products = new ProductRepository();
        var views = new SuiViewEndpoint(settings, store, new ObjectMapper().findAndRegisterModules())
                .register(CounterPage::new)
                .register(SupplierPage::new)
                .register(() -> new ProductsPage(products));
        products.onChange(() -> views.publish(ProductsPage.PRODUCTS));
        var document = new SuiHtmlDocument(new SuiServerRenderer());
        var router = new UiRouter()
                .add(views)
                .handle(HOME, request -> UiResponse.navigate("/products"))
                .handle(MODE, StatefulDemo::mode)
                .shell((request, page) -> UiResponse.html(document.render(page, isSpa(request) ? SPA_PAGE : SSR_PAGE)));

        var server = UiHttpServer.on(router).port(port);
        // An instance belongs to its owner, and an anonymous owner lives in the session, which this server
        // keeps in memory: a durable store also needs an owner that outlives a restart.
        if (!(store instanceof InMemoryViewStateStore)) server.customize(StatefulDemo::browserAsUser);
        try (var started = server.start()) {
            System.out.println("stateful demo on http://localhost:" + started.port() + ", state kept on the "
                    + location.name().toLowerCase() + (location == StateLocation.SERVER ? " in " + storeName : ""));
            Thread.currentThread().join();
        }
    }

    private static PostgresViewStateStore postgresStore(String url, String user, String password) {
        var dataSource = new PGSimpleDataSource();
        dataSource.setUrl(url);
        dataSource.setUser(user);
        dataSource.setPassword(password);
        var store = new PostgresViewStateStore(dataSource);
        store.createSchema();
        return store;
    }

    /**
     * A stand-in for a login: each browser is a user named by a long-lived
     * cookie, so it finds its instances again after a restart.
     */
    private static void browserAsUser(HttpExchange exchange, UiRequest.Builder request) {
        String browser = null;
        for (String header : exchange.getRequestHeaders().getOrDefault("Cookie", List.of())) {
            for (String cookie : header.split(";")) {
                String[] pair = cookie.trim().split("=", 2);
                if (pair.length == 2 && pair[0].equals(BROWSER_COOKIE) && pair[1].matches("[A-Za-z0-9_-]{22}")) {
                    browser = pair[1];
                }
            }
        }
        if (browser == null) {
            byte[] bytes = new byte[16];
            new SecureRandom().nextBytes(bytes);
            browser = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            exchange.getResponseHeaders().add("Set-Cookie",
                    BROWSER_COOKIE + "=" + browser + "; Path=/; Max-Age=2592000; HttpOnly; SameSite=Lax");
        }
        String user = "browser-" + browser;
        request.user(() -> user);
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
