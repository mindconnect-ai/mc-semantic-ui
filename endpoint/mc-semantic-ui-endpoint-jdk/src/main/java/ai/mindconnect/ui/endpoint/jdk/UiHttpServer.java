package ai.mindconnect.ui.endpoint.jdk;

import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.UiSession;
import ai.mindconnect.ui.endpoint.UiUploadedFile;
import ai.mindconnect.ui.assets.SuiAssetRegistry;
import ai.mindconnect.ui.model.UiPage;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Serves the routes of a {@link UiRouter} from the HTTP server that ships
 * with the JDK. No web framework and no dependency: for tests, demos and
 * small tools, not for the open internet — it has no login, no CSRF check and
 * keeps uploads and sessions in memory.
 *
 * <pre>{@code
 * try (var server = UiHttpServer.on(router).port(8080).start()) {
 *     ...
 * }
 * }</pre>
 *
 * <p>Besides the routes it serves files from the classpath, as Spring Boot
 * does: the Semantic UI stylesheets and scripts under {@code /sui/**}, and
 * whatever the application keeps in {@code static/}. That is all a page
 * needs to run as a live SPA: pass the bootstrap script's address to
 * {@code SuiHtmlDocument} in {@link Builder#html}.
 */
public final class UiHttpServer implements AutoCloseable {

    private static final String SESSION_COOKIE = "SUI_SESSION";
    /** The exchange attribute under which the endpoint's own headers wait to be sent. */
    private static final String HEADERS = UiHttpServer.class.getName() + ".headers";
    /** The exchange attribute under which the endpoint's cookies wait to be sent. */
    private static final String COOKIES = UiHttpServer.class.getName() + ".cookies";
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private final UiRouter router;
    private final Function<UiPage, String> html;
    private final BiConsumer<HttpExchange, UiRequest.Builder> customizer;
    private final SuiAssetRegistry assets;
    private final Map<String, StoredSession> sessions = new ConcurrentHashMap<>();
    private final long sessionTimeoutNanos;
    private final long maxBodySize;
    private final HttpServer server;
    private final ExecutorService executor;

    private UiHttpServer(Builder b) throws IOException {
        this.router = b.router;
        this.html = b.html;
        this.customizer = b.customizer;
        this.assets = b.assets;
        this.sessionTimeoutNanos = b.sessionTimeout.toNanos();
        this.maxBodySize = b.maxBodySize;
        this.server = HttpServer.create(new InetSocketAddress(b.host, b.port), 0);
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
    }

    public static Builder on(UiRouter router) {
        return new Builder(router);
    }

    /** The port the server listens on; the real one when it was started on port 0. */
    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    public static final class Builder {

        private final UiRouter router;
        private String host = "127.0.0.1";
        private int port;
        private Function<UiPage, String> html;
        private BiConsumer<HttpExchange, UiRequest.Builder> customizer = (exchange, request) -> { };
        private SuiAssetRegistry assets;
        private Duration sessionTimeout = Duration.ofMinutes(30);
        private long maxBodySize;

        private Builder(UiRouter router) {
            this.router = router;
        }

        /** The port to listen on; 0, the default, picks a free one. */
        public Builder port(int port) {
            this.port = port;
            return this;
        }

        /** The address to listen on; the local machine only unless told otherwise. */
        public Builder host(String host) {
            this.host = host;
            return this;
        }

        /**
         * How a page becomes an HTML document for a browser, typically
         * {@code new SuiHtmlDocument(renderer)::render}. Without it every page
         * is answered as JSON.
         */
        public Builder html(Function<UiPage, String> html) {
            this.html = html;
            return this;
        }

        /**
         * Serves the asset registry at {@code /sui/assets} and
         * {@code /sui/assets.js}, so a SPA bootstrap can install the
         * extensions that are on the classpath.
         */
        public Builder assets(SuiAssetRegistry assets) {
            this.assets = assets;
            return this;
        }

        /**
         * How long a session is kept after it was last used; 30 minutes unless
         * told otherwise. Zero or less keeps sessions until the server stops.
         */
        public Builder sessionTimeout(Duration timeout) {
            this.sessionTimeout = timeout == null ? Duration.ZERO : timeout;
            return this;
        }

        /**
         * The most bytes a call may send; zero or less, the default, for no
         * limit. A larger body is not read: an endpoint that reads it gets
         * {@link UiRequest.TooLargeException}, which the router answers as
         * {@link UiResponse#tooLarge} unless it maps it to something else.
         */
        public Builder maxBodySize(long bytes) {
            this.maxBodySize = bytes;
            return this;
        }

        /** Adds what only this host knows to every request: a user, a tenant. */
        public Builder customize(BiConsumer<HttpExchange, UiRequest.Builder> customizer) {
            this.customizer = customizer;
            return this;
        }

        public UiHttpServer start() throws IOException {
            return new UiHttpServer(this);
        }
    }

    // ── one call ──────────────────────────────────────────────────────────

    private void handle(HttpExchange exchange) throws IOException {
        boolean keepOpen = false;
        try {
            String path = exchange.getRequestURI().getRawPath();
            if ("GET".equals(exchange.getRequestMethod()) && assets != null && assetList(exchange, path)) {
                return;
            }
            if ("GET".equals(exchange.getRequestMethod())) {
                var route = router.find("GET", path);
                if (route.isEmpty()) {
                    // No route: perhaps a file. Routes go first, so a file can never shadow an endpoint.
                    if (!staticFile(exchange, path)) status(exchange, 404);
                    return;
                }
                keepOpen = write(exchange, router.dispatch(read(exchange, route.get(), new Body(exchange, maxBodySize))));
                return;
            }
            var body = new Body(exchange, maxBodySize);
            var found = router.find(body.method(exchange.getRequestMethod()), path);
            if (found.isEmpty()) {
                status(exchange, 404);
                return;
            }
            UiResponse response = router.dispatch(read(exchange, found.get(), body));
            keepOpen = write(exchange, response);
        } catch (Exception e) {
            // Nothing sent yet in the usual case; if headers are out already this throws and the
            // connection is dropped, which is all that is left to do.
            try {
                text(exchange, 500, "text/plain; charset=utf-8", String.valueOf(e));
            } catch (IOException | RuntimeException alreadyAnswering) {
                // dropped below
            }
        } finally {
            if (!keepOpen) exchange.close();
        }
    }

    /** What a request carried, read once: the route may depend on it, and so does the request. */
    private static final class Body {

        final String contentType;
        final String media;
        final byte[] bytes;
        /** Why the body was not read, or null when it was. */
        final String tooLarge;
        private Map<String, List<String>> fields;

        Body(HttpExchange exchange, long limit) throws IOException {
            this.contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            this.media = contentType == null ? "" : contentType.split(";")[0].trim().toLowerCase();
            byte[] read = limit <= 0 || announced(exchange) > limit ? null
                    : exchange.getRequestBody().readNBytes((int) Math.min(limit + 1, Integer.MAX_VALUE));
            if (limit > 0 && (read == null || read.length > limit)) {
                this.bytes = new byte[0];
                this.tooLarge = "The request is larger than the " + limit + " bytes the server takes";
            } else {
                this.bytes = read != null ? read : exchange.getRequestBody().readAllBytes();
                this.tooLarge = null;
            }
        }

        /** The length the client announced, or -1. */
        private static long announced(HttpExchange exchange) {
            try {
                String length = exchange.getRequestHeaders().getFirst("Content-Length");
                return length == null ? -1 : Long.parseLong(length.trim());
            } catch (NumberFormatException unreadable) {
                return -1;
            }
        }

        Map<String, List<String>> fields() {
            if (fields == null) fields = pairs(new String(bytes, StandardCharsets.UTF_8));
            return fields;
        }

        /**
         * The verb that is meant. An HTML form can only POST, so a page
         * without JavaScript sends DELETE, PUT and PATCH as a POST with a
         * hidden {@code _method} field; this is where that is undone.
         */
        String method(String sent) {
            if (!"POST".equals(sent) || !media.equals("application/x-www-form-urlencoded")) return sent;
            List<String> override = fields().get("_method");
            if (override == null || override.isEmpty()) return sent;
            String verb = override.get(0).toUpperCase();
            return verb.equals("DELETE") || verb.equals("PUT") || verb.equals("PATCH") ? verb : sent;
        }
    }

    private UiRequest read(HttpExchange exchange, UiRequest.Builder builder, Body sent) throws IOException {
        // The Host header as it came: this server sits behind no proxy whose forwarded headers it could trust.
        builder.query(pairs(exchange.getRequestURI().getRawQuery()))
                .headers(exchange.getRequestHeaders())
                .host(exchange.getRequestHeaders().getFirst("Host"))
                .session(session(exchange));
        String language = exchange.getRequestHeaders().getFirst("Accept-Language");
        if (language != null && !language.isBlank()) {
            builder.locale(java.util.Locale.forLanguageTag(language.split("[,;]")[0].trim()));
        }

        String media = sent.media;
        byte[] body = sent.bytes;
        if (sent.tooLarge != null) {
            builder.tooLarge(sent.tooLarge);
        } else if (media.equals("application/x-www-form-urlencoded")) {
            var fields = new LinkedHashMap<>(sent.fields());
            fields.remove("_method");
            builder.fields(fields);
        } else if (media.equals("multipart/form-data")) {
            multipart(body, boundary(sent.contentType), builder);
        } else if (media.equals("application/json") || media.endsWith("+json")) {
            builder.json(new String(body, StandardCharsets.UTF_8));
        }
        customizer.accept(exchange, builder);
        return builder.build();
    }

    /** @return whether the exchange stays open after this call, as a stream's does */
    private boolean write(HttpExchange exchange, UiResponse response) throws IOException {
        switch (response) {
            case UiResponse.WithHeaders with -> {
                var headers = new java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
                headers.putAll(with.headers());
                if (with.caching() != null && !headers.containsKey("Cache-Control")) {
                    headers.put("Cache-Control", (with.caching().forEveryone() ? "public" : "private")
                            + ", max-age=" + with.caching().duration().toSeconds());
                }
                exchange.setAttribute(HEADERS, headers);
                exchange.setAttribute(COOKIES, with.cookies());
                return write(exchange, with.response());
            }
            case UiResponse.Page page -> {
                if (html != null && wantsHtml(exchange)) {
                    text(exchange, 200, "text/html; charset=utf-8", html.apply(page.page()));
                } else {
                    text(exchange, 200, "application/json", MAPPER.writeValueAsString(page.page()));
                }
            }
            case UiResponse.Patch patch -> text(exchange, 200, "application/json", MAPPER.writeValueAsString(patch.patch()));
            case UiResponse.Text text -> text(exchange, 200, textType(text.contentType()), text.text() == null ? "" : text.text());
            case UiResponse.NotFound notFound -> reason(exchange, 404, notFound.message(), notFound.contentType());
            case UiResponse.TooLarge tooLarge -> reason(exchange, 413, tooLarge.message(), tooLarge.contentType());
            case UiResponse.Unavailable unavailable ->
                    reason(exchange, 503, unavailable.message(), unavailable.contentType());
            case UiResponse.Failed failed -> reason(exchange, 500, failed.message(), failed.contentType());
            case UiResponse.Forbidden forbidden -> reason(exchange, 403, forbidden.message(), forbidden.contentType());
            case UiResponse.Unauthorized unauthorized ->
                    reason(exchange, 401, unauthorized.message(), unauthorized.contentType());
            case UiResponse.Invalid invalid -> reason(exchange, 400, invalid.message(), invalid.contentType());
            case UiResponse.Navigate navigate -> {
                exchange.getResponseHeaders().set("Location", navigate.url());
                status(exchange, 303);
            }
            case UiResponse.Done done -> status(exchange, 204);
            case UiResponse.Json json -> text(exchange, 200, "application/json", MAPPER.writeValueAsString(json.value()));
            case UiResponse.File file -> {
                var headers = exchange.getResponseHeaders();
                headers.set("Content-Type", readable(file.contentType()) ? file.contentType() : "application/octet-stream");
                headers.set("Content-Disposition", (file.attachment() ? "attachment" : "inline") + "; filename*=UTF-8''"
                        + URLEncoder.encode(file.name(), StandardCharsets.UTF_8).replace("+", "%20"));
                // The type is the one the endpoint named: a browser must not guess another from the bytes.
                headers.set("X-Content-Type-Options", "nosniff");
                // To this server 0 means "length unknown, send chunked" and -1 "no body at all".
                send(exchange, 200, file.size() > 0 ? file.size() : file.size() == 0 ? -1 : 0);
                if (file.size() != 0) {
                    try (var out = exchange.getResponseBody()) {
                        file.content().writeTo(out);
                    }
                }
            }
            case UiResponse.Stream stream -> {
                var headers = exchange.getResponseHeaders();
                headers.set("Content-Type", "text/event-stream");
                headers.set("Cache-Control", "no-cache");
                if (stream.channelId() != null) headers.set("Sui-Stream-Channel", stream.channelId());
                if (stream.label() != null) headers.set("Sui-Stream-Label", stream.label());
                if (stream.returnHref() != null) headers.set("Sui-Stream-Return-Href", stream.returnHref());
                send(exchange, 200, 0);
                exchange.getResponseBody().flush();
                stream.open().accept(new ExchangeSink(exchange));
                return true;
            }
        }
        return false;
    }

    /** HTML for a browser loading the address, JSON for everything that does not name HTML first. */
    private static boolean wantsHtml(HttpExchange exchange) {
        String accept = exchange.getRequestHeaders().getFirst("Accept");
        if (accept == null) return false;
        int html = accept.indexOf("text/html");
        int json = accept.indexOf("application/json");
        return html >= 0 && (json < 0 || html < json);
    }

    private static void status(HttpExchange exchange, int status) throws IOException {
        send(exchange, status, -1);
    }

    /** Sends the status and the headers, the endpoint's own last so that they win. */
    @SuppressWarnings("unchecked")
    private static void send(HttpExchange exchange, int status, long length) throws IOException {
        if (exchange.getAttribute(HEADERS) instanceof Map<?, ?> headers) {
            ((Map<String, String>) headers).forEach(exchange.getResponseHeaders()::set);
        }
        if (exchange.getAttribute(COOKIES) instanceof List<?> cookies) {
            for (Object cookie : cookies) exchange.getResponseHeaders().add("Set-Cookie", setCookie((UiResponse.Cookie) cookie));
        }
        exchange.sendResponseHeaders(status, length);
    }

    /** A cookie as its {@code Set-Cookie} header; this server speaks plain HTTP, so it is secure only when it says so. */
    private static String setCookie(UiResponse.Cookie cookie) {
        var header = new StringBuilder(cookie.name()).append('=').append(cookie.value())
                .append("; Path=").append(cookie.path() == null ? "/" : cookie.path());
        if (cookie.maxAge() != null) header.append("; Max-Age=").append(cookie.maxAge().toSeconds());
        if (cookie.httpOnly()) header.append("; HttpOnly");
        if (cookie.secure()) header.append("; Secure");
        if (cookie.sameSite() != null) header.append("; SameSite=").append(cookie.sameSite());
        return header.toString();
    }

    /** Whether a content type reads as {@code type/subtype}, with or without parameters. */
    private static boolean readable(String contentType) {
        return contentType != null && contentType.matches("[\\w!#$&^.+-]+/[\\w!#$&^.+*-]+\\s*(;.*)?");
    }

    /** The content type of a text answer: plain when it names none, and always UTF-8, which is what this server writes. */
    private static String textType(String contentType) {
        String type = readable(contentType) ? contentType.split(";", 2)[0].strip() : "text/plain";
        return type + "; charset=utf-8";
    }

    /** A status with its reason, plain text unless it names a type; with no reason, a status and nothing else. */
    private static void reason(HttpExchange exchange, int status, String message, String contentType) throws IOException {
        if (message == null || message.isEmpty()) status(exchange, status);
        else text(exchange, status, textType(contentType), message);
    }

    private static void text(HttpExchange exchange, int status, String contentType, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        send(exchange, status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) exchange.getResponseBody().write(bytes);
    }

    // ── static files, session ─────────────────────────────────────────────

    /** Where a jar keeps files meant for the browser; the same folders Spring Boot serves. */
    private static final List<String> STATIC_FOLDERS = List.of("META-INF/resources", "static", "public");

    /**
     * Serves a file from the classpath: {@code /sui/sui.css} from
     * {@code META-INF/resources/sui/sui.css}, where the core's jar keeps its
     * stylesheets and scripts, and an application's own from {@code static/}.
     */
    private static boolean staticFile(HttpExchange exchange, String path) throws IOException {
        if (path.contains("..") || path.endsWith("/")) return false;
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) loader = UiHttpServer.class.getClassLoader();
        for (String folder : STATIC_FOLDERS) {
            try (InputStream in = loader.getResourceAsStream(folder + path)) {
                if (in == null) continue;
                exchange.getResponseHeaders().set("Content-Type", mediaType(path));
                bytes(exchange, in.readAllBytes());
                return true;
            }
        }
        return false;
    }

    private static String mediaType(String path) {
        String extension = path.substring(path.lastIndexOf('.') + 1).toLowerCase();
        return switch (extension) {
            case "css" -> "text/css; charset=utf-8";
            case "js", "mjs" -> "text/javascript; charset=utf-8";
            case "html" -> "text/html; charset=utf-8";
            case "json", "map" -> "application/json";
            case "svg" -> "image/svg+xml";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "ico" -> "image/x-icon";
            case "woff2" -> "font/woff2";
            default -> "application/octet-stream";
        };
    }

    /**
     * The asset registry's two addresses, which a SPA bootstrap imports to
     * install every extension on the classpath: the list as JSON and the
     * module that loads them.
     */
    private boolean assetList(HttpExchange exchange, String path) throws IOException {
        if (path.equals("/sui/assets.js")) {
            text(exchange, 200, "text/javascript; charset=utf-8", assets.moduleScript(""));
            return true;
        }
        if (path.equals("/sui/assets")) {
            text(exchange, 200, "application/json", MAPPER.writeValueAsString(assets.describe("")));
            return true;
        }
        return false;
    }

    private static void bytes(HttpExchange exchange, byte[] bytes) throws IOException {
        exchange.sendResponseHeaders(200, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) exchange.getResponseBody().write(bytes);
    }

    /** A session's values and when it was last used. */
    private static final class StoredSession {
        final UiSession values = UiSession.inMemory();
        volatile long lastUsed = System.nanoTime();
    }

    /**
     * The caller's session. One that is known and still fresh is found
     * through its cookie. A new one is only made when the handler first asks
     * for a value, so a call that keeps no state costs no session and sets no
     * cookie.
     */
    private UiSession session(HttpExchange exchange) {
        StoredSession known = fresh(cookie(exchange));
        if (known != null) {
            known.lastUsed = System.nanoTime();
            return known.values;
        }
        return new UiSession() {
            private StoredSession created;

            private synchronized StoredSession stored() {
                if (created == null) {
                    forgetExpired();
                    String id = UUID.randomUUID().toString();
                    created = new StoredSession();
                    sessions.put(id, created);
                    exchange.getResponseHeaders().add("Set-Cookie",
                            SESSION_COOKIE + "=" + id + "; Path=/; HttpOnly; SameSite=Lax");
                }
                return created;
            }

            @Override
            public <T> T get(String key, java.util.function.Supplier<T> create) {
                return stored().values.get(key, create);
            }

            @Override
            public synchronized <T> T get(String key) {
                return created == null ? null : created.values.get(key);
            }

            @Override
            public synchronized void remove(String key) {
                if (created != null) created.values.remove(key);
            }

            @Override
            public void put(String key, Object value) {
                if (value == null) remove(key);
                else stored().values.put(key, value);
            }
        };
    }

    private static String cookie(HttpExchange exchange) {
        for (String header : exchange.getRequestHeaders().getOrDefault("Cookie", List.of())) {
            for (String cookie : header.split(";")) {
                String[] pair = cookie.trim().split("=", 2);
                if (pair.length == 2 && pair[0].equals(SESSION_COOKIE)) return pair[1];
            }
        }
        return null;
    }

    /** The session with this id, unless it is unknown or has been idle for too long. */
    private StoredSession fresh(String id) {
        if (id == null) return null;
        StoredSession session = sessions.get(id);
        if (session == null) return null;
        if (expired(session)) {
            sessions.remove(id, session);
            return null;
        }
        return session;
    }

    private boolean expired(StoredSession session) {
        return sessionTimeoutNanos > 0 && System.nanoTime() - session.lastUsed > sessionTimeoutNanos;
    }

    /** Drops every session that has timed out. Done when a new one is made: no timer, and the map cannot only grow. */
    private void forgetExpired() {
        sessions.values().removeIf(this::expired);
    }

    /** How many sessions are being kept; for tests and for watching a long-running tool. */
    public int sessions() {
        return sessions.size();
    }

    // ── parsing ───────────────────────────────────────────────────────────

    private static Map<String, List<String>> pairs(String encoded) {
        var all = new LinkedHashMap<String, List<String>>();
        if (encoded == null || encoded.isEmpty()) return all;
        for (String pair : encoded.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            all.computeIfAbsent(name, n -> new ArrayList<>()).add(value);
        }
        return all;
    }

    private static String boundary(String contentType) {
        for (String part : contentType.split(";")) {
            String p = part.trim();
            if (p.startsWith("boundary=")) {
                String boundary = p.substring("boundary=".length());
                return boundary.startsWith("\"") ? boundary.substring(1, boundary.length() - 1) : boundary;
            }
        }
        throw new IllegalArgumentException("multipart request without a boundary");
    }

    /**
     * Splits a {@code multipart/form-data} body into fields and files. Read
     * as ISO-8859-1 so that one char is one byte and positions in the text are
     * positions in the body; names and field values are decoded as UTF-8.
     */
    private static void multipart(byte[] body, String boundary, UiRequest.Builder builder) {
        String text = new String(body, StandardCharsets.ISO_8859_1);
        String delimiter = "--" + boundary;
        var fields = new LinkedHashMap<String, List<String>>();
        var files = new ArrayList<UiUploadedFile>();

        int at = text.indexOf(delimiter);
        while (at >= 0) {
            int start = at + delimiter.length();
            if (text.startsWith("--", start)) break;            // the closing delimiter
            start = text.indexOf("\r\n", start) + 2;
            int next = text.indexOf("\r\n" + delimiter, start);
            if (next < 0) break;
            int headersEnd = text.indexOf("\r\n\r\n", start);
            if (headersEnd < 0 || headersEnd > next) break;

            String name = null, fileName = null, type = null;
            for (String header : text.substring(start, headersEnd).split("\r\n")) {
                String lower = header.toLowerCase();
                if (lower.startsWith("content-disposition:")) {
                    name = utf8(parameter(header, "name"));
                    fileName = utf8(parameter(header, "filename"));
                } else if (lower.startsWith("content-type:")) {
                    type = header.substring(header.indexOf(':') + 1).trim();
                }
            }
            int from = headersEnd + 4;
            if (name != null && fileName != null) {
                byte[] content = java.util.Arrays.copyOfRange(body, from, next);
                files.add(new UiUploadedFile(name, fileName, type, content.length,
                        () -> new ByteArrayInputStream(content)));
            } else if (name != null) {
                fields.computeIfAbsent(name, n -> new ArrayList<>())
                        .add(new String(body, from, next - from, StandardCharsets.UTF_8));
            }
            at = next + 2;
        }
        builder.fields(fields).uploads(files);
    }

    private static String parameter(String header, String name) {
        var matcher = java.util.regex.Pattern.compile("[;\\s]" + name + "=\"([^\"]*)\"").matcher(header);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String utf8(String latin1) {
        return latin1 == null ? null : new String(latin1.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
    }

    // ── streaming ─────────────────────────────────────────────────────────

    /** Writes events to the open exchange as server-sent events; one at a time, from any thread. */
    private static final class ExchangeSink implements UiEventSink {

        private final HttpExchange exchange;
        private final OutputStream out;
        private final List<Runnable> whenClosed = new ArrayList<>();
        private boolean closed;

        ExchangeSink(HttpExchange exchange) {
            this.exchange = exchange;
            this.out = exchange.getResponseBody();
        }

        @Override
        public void send(String event, Object data) {
            write(UiEventSink.frame(event, null, data));
        }

        @Override
        public void send(String event, long id, Object data) {
            write(UiEventSink.frame(event, id, data));
        }

        @Override
        public void heartbeat() {
            write(HEARTBEAT_FRAME);
        }

        private void write(String frame) {
            synchronized (this) {
                if (closed) return;
                try {
                    out.write(frame.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    return;
                } catch (IOException clientGone) {
                    // fall through and close
                }
            }
            close();
        }

        @Override
        public void close() {
            List<Runnable> callbacks;
            synchronized (this) {
                if (closed) return;
                closed = true;
                callbacks = List.copyOf(whenClosed);
                whenClosed.clear();
            }
            exchange.close();
            callbacks.forEach(Runnable::run);
        }

        @Override
        public void onClose(Runnable callback) {
            synchronized (this) {
                if (!closed) {
                    whenClosed.add(callback);
                    return;
                }
            }
            callback.run();
        }
    }
}
