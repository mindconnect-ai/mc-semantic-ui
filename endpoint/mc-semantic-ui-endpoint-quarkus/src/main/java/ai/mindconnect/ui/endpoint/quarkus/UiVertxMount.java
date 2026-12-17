package ai.mindconnect.ui.endpoint.quarkus;

import ai.mindconnect.ui.assets.SuiAssetRegistry;
import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.UiSession;
import ai.mindconnect.ui.endpoint.UiUploadedFile;
import ai.mindconnect.ui.model.UiPage;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.vertx.core.MultiMap;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import io.vertx.ext.web.handler.BodyHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Function;

/**
 * Serves the routes of a {@link UiRouter} from a Vert.x Web {@link Router},
 * which is what Quarkus answers HTTP with. In a Quarkus application
 * {@link UiEndpointRoutes} does the mounting; this class is for an
 * application that mounts by hand, and it needs Vert.x Web only.
 *
 * <pre>{@code
 * void mount(@Observes Router http) {
 *     UiVertxMount.of(router).mount(http);
 * }
 * }</pre>
 *
 * <p>A call the router has no route for is passed on, so the host's own
 * routes and its static files answer as before; Quarkus serves the Semantic
 * UI stylesheets and scripts under {@code /sui/**} from the core's jar by
 * itself. Handlers run on a worker thread and may block. Sessions are kept
 * in memory.
 */
public final class UiVertxMount {

    private static final String SESSION_COOKIE = "SUI_SESSION";
    /** The context key that marks a call one of the routes answers. */
    private static final String ROUTED = UiVertxMount.class.getName() + ".routed";
    /** The context key under which the endpoint's own headers wait to be sent. */
    private static final String HEADERS = UiVertxMount.class.getName() + ".headers";
    /** The verbs a call other than GET is looked up under; a form may mean another one than it sent. */
    private static final List<String> VERBS = List.of("POST", "PUT", "DELETE", "PATCH");

    private final UiRouter router;
    private final ObjectMapper mapper;
    private final Function<UiPage, String> html;
    private final List<UiRequestCustomizer> customizers;
    private final List<UiCallInterceptor> interceptors;
    private final SuiAssetRegistry assets;
    private final long sessionTimeoutNanos;
    private final long maxBodySize;
    private final Map<String, StoredSession> sessions = new ConcurrentHashMap<>();

    private UiVertxMount(Builder b) {
        this.router = b.router;
        this.mapper = b.mapper;
        this.html = b.html;
        this.customizers = List.copyOf(b.customizers);
        this.interceptors = List.copyOf(b.interceptors);
        this.assets = b.assets;
        this.sessionTimeoutNanos = b.sessionTimeout.toNanos();
        this.maxBodySize = b.maxBodySize;
    }

    public static Builder of(UiRouter router) {
        return new Builder(router);
    }

    public static final class Builder {

        private final UiRouter router;
        private ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        private Function<UiPage, String> html;
        private final List<UiRequestCustomizer> customizers = new ArrayList<>();
        private final List<UiCallInterceptor> interceptors = new ArrayList<>();
        private SuiAssetRegistry assets;
        private Duration sessionTimeout = Duration.ofMinutes(30);
        private long maxBodySize;

        private Builder(UiRouter router) {
            this.router = router;
        }

        /** The mapper bodies are read and answers are written with; one of its own unless told otherwise. */
        public Builder mapper(ObjectMapper mapper) {
            this.mapper = mapper;
            return this;
        }

        /**
         * How a page becomes an HTML document for a browser, typically
         * {@code new SuiHtmlDocument(renderer)::render}. Without it every page
         * is answered as JSON, unless the router has a shell.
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
         * told otherwise. Zero or less keeps sessions until the application stops.
         */
        public Builder sessionTimeout(Duration timeout) {
            this.sessionTimeout = timeout == null ? Duration.ZERO : timeout;
            return this;
        }

        /**
         * The most bytes a call may send; zero or less, the default, for no
         * limit of its own. A larger body is not read: an endpoint that reads
         * it gets {@link UiRequest.TooLargeException}, which the router
         * answers as {@link UiResponse#tooLarge} unless it maps it to
         * something else. Quarkus has a limit of its own,
         * {@code quarkus.http.limits.max-body-size}, which answers a bare 413
         * before any route is asked: keep it above this one.
         */
        public Builder maxBodySize(long bytes) {
            this.maxBodySize = bytes;
            return this;
        }

        /** Adds what only this host knows to every request: a user, a tenant. */
        public Builder customize(UiRequestCustomizer customizer) {
            this.customizers.add(customizer);
            return this;
        }

        /** Runs around the answering of every call; the first one added is the outermost. */
        public Builder around(UiCallInterceptor interceptor) {
            this.interceptors.add(interceptor);
            return this;
        }

        /** Mounts the routes on {@code http}, in front of the routes added to it later. */
        public UiVertxMount mount(Router http) {
            var mount = new UiVertxMount(this);
            mount.addTo(http);
            return mount;
        }
    }

    /** How many sessions are being kept; for tests and for watching a long-running application. */
    public int sessions() {
        return sessions.size();
    }

    // ── mounting ──────────────────────────────────────────────────────────

    private void addTo(Router http) {
        if (assets != null) {
            http.get("/sui/assets.js").handler(context -> assetList(context, "js", "text/javascript; charset=utf-8",
                    () -> assets.moduleScript("")));
            http.get("/sui/assets").handler(context -> assetList(context, "json", "application/json",
                    () -> mapper.writeValueAsString(assets.describe(""))));
        }
        BodyHandler body = BodyHandler.create(uploadsDirectory()).setDeleteUploadedFilesOnEnd(true);
        if (maxBodySize > 0) body.setBodyLimit(maxBodySize);
        // On the event loop: is this one of ours? Only then is the body read.
        http.route().handler(context -> {
            String method = context.request().method().name();
            String path = context.request().path();
            boolean routed = "GET".equals(method) ? router.find("GET", path).isPresent()
                    : VERBS.stream().anyMatch(verb -> router.find(verb, path).isPresent());
            if (!routed) {
                context.next();
                return;
            }
            context.put(ROUTED, Boolean.TRUE);
            body.handle(context);
        }).failureHandler(context -> {
            // The body handler refuses a body above the limit before the handler below is reached.
            if (context.statusCode() == 413 && context.get(ROUTED) != null && !context.response().headWritten()) {
                context.vertx().executeBlocking(() -> {
                    answer(context, "The request is larger than the " + maxBodySize + " bytes the server takes");
                    return null;
                }, false).onFailure(context::fail);
            } else {
                context.next();
            }
        });
        http.route().blockingHandler(context -> {
            if (context.get(ROUTED) == null) {
                context.next();
                return;
            }
            try {
                answer(context, null);
            } catch (Exception e) {
                context.fail(e);
            }
        }, false);
    }

    private static String uploadsDirectory() {
        return Path.of(System.getProperty("java.io.tmpdir"), "sui-uploads").toString();
    }

    private interface Text {
        String write() throws Exception;
    }

    /** The asset registry's two addresses, revalidated on each load so a changed classpath shows. */
    private void assetList(RoutingContext context, String variant, String contentType, Text text) {
        String etag = assets.etag("", variant);
        HttpServerResponse out = context.response().putHeader("Cache-Control", "no-cache").putHeader("ETag", etag);
        if (etag.equals(context.request().getHeader("If-None-Match"))) {
            out.setStatusCode(304).end();
            return;
        }
        try {
            text(out, 200, contentType, text.write());
        } catch (Exception e) {
            context.fail(e);
        }
    }

    // ── one call ──────────────────────────────────────────────────────────

    /** @param tooLarge why the body was not read, or null when it was */
    private void answer(RoutingContext context, String tooLarge) throws Exception {
        around(context, 0, () -> {
            MultiMap form = context.request().formAttributes();
            String media = media(context);
            Optional<UiRequest.Builder> found = router.find(method(context, media, form), context.request().path());
            if (found.isEmpty()) {
                context.response().setStatusCode(404).end();
                return null;
            }
            write(context, router.dispatch(read(context, found.get(), media, form, tooLarge)));
            return null;
        });
    }

    private void around(RoutingContext context, int index, java.util.concurrent.Callable<Void> call) throws Exception {
        if (index == interceptors.size()) {
            call.call();
            return;
        }
        interceptors.get(index).around(context, () -> {
            around(context, index + 1, call);
            return null;
        });
    }

    /**
     * The verb that is meant. An HTML form can only POST, so a page without
     * JavaScript sends DELETE, PUT and PATCH as a POST with a hidden
     * {@code _method} field; this is where that is undone.
     */
    private static String method(RoutingContext context, String media, MultiMap form) {
        String sent = context.request().method().name();
        if (!"POST".equals(sent) || !media.equals("application/x-www-form-urlencoded")) return sent;
        String override = form.get("_method");
        if (override == null) return sent;
        String verb = override.toUpperCase(Locale.ROOT);
        return verb.equals("DELETE") || verb.equals("PUT") || verb.equals("PATCH") ? verb : sent;
    }

    private UiRequest read(RoutingContext context, UiRequest.Builder builder, String media, MultiMap form,
                           String tooLarge) {
        // The authority as Vert.x sees it: behind a proxy, what quarkus.http.proxy lets through.
        builder.query(values(context.queryParams()))
                .headers(values(context.request().headers()))
                .host(context.request().authority() == null ? null : context.request().authority().toString())
                .session(session(context))
                .mapper(mapper);
        String language = context.request().getHeader("Accept-Language");
        if (language != null && !language.isBlank()) {
            builder.locale(Locale.forLanguageTag(language.split("[,;]")[0].trim()));
        }
        if (tooLarge != null) {
            builder.tooLarge(tooLarge);
        } else if (media.equals("application/x-www-form-urlencoded") || media.equals("multipart/form-data")) {
            Map<String, List<String>> fields = values(form);
            fields.remove("_method");
            builder.fields(fields);
            List<UiUploadedFile> files = new ArrayList<>();
            context.fileUploads().forEach(upload -> files.add(new UiUploadedFile(upload.name(), upload.fileName(),
                    upload.contentType(), upload.size(), () -> Files.newInputStream(Path.of(upload.uploadedFileName())))));
            builder.uploads(files);
        } else if (media.equals("application/json") || media.endsWith("+json")) {
            builder.json(context.body() == null || context.body().isEmpty() ? "" : context.body().asString());
        }
        customizers.forEach(customizer -> customizer.customize(context, builder));
        return builder.build();
    }

    private void write(RoutingContext context, UiResponse response) throws Exception {
        HttpServerResponse out = context.response();
        switch (response) {
            case UiResponse.WithHeaders with -> {
                var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
                headers.putAll(with.headers());
                if (with.caching() != null && !headers.containsKey("Cache-Control")) {
                    headers.put("Cache-Control", (with.caching().forEveryone() ? "public" : "private")
                            + ", max-age=" + with.caching().duration().toSeconds());
                }
                // Set when the head goes out, after the adapter's own, so the endpoint's win; of two
                // answers that name the same header the outer one does.
                Map<String, String> own = context.get(HEADERS);
                if (own == null) {
                    Map<String, String> first = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                    context.put(HEADERS, first);
                    out.headersEndHandler(head -> first.forEach(out::putHeader));
                    own = first;
                }
                headers.forEach(own::putIfAbsent);
                with.cookies().forEach(cookie -> out.headers().add("Set-Cookie", setCookie(cookie)));
                write(context, with.response());
            }
            case UiResponse.Page page -> {
                if (html != null && wantsHtml(context)) {
                    text(out, 200, "text/html; charset=utf-8", html.apply(page.page()));
                } else {
                    text(out, 200, "application/json", mapper.writeValueAsString(page.page()));
                }
            }
            case UiResponse.Patch patch -> text(out, 200, "application/json", mapper.writeValueAsString(patch.patch()));
            case UiResponse.Text text -> text(out, 200, textType(text.contentType()), text.text() == null ? "" : text.text());
            case UiResponse.NotFound notFound -> reason(out, 404, notFound.message(), notFound.contentType());
            case UiResponse.TooLarge tooLarge -> reason(out, 413, tooLarge.message(), tooLarge.contentType());
            case UiResponse.Unavailable unavailable -> reason(out, 503, unavailable.message(), unavailable.contentType());
            case UiResponse.Failed failed -> reason(out, 500, failed.message(), failed.contentType());
            case UiResponse.Forbidden forbidden -> reason(out, 403, forbidden.message(), forbidden.contentType());
            case UiResponse.Unauthorized unauthorized -> reason(out, 401, unauthorized.message(), unauthorized.contentType());
            case UiResponse.Invalid invalid -> reason(out, 400, invalid.message(), invalid.contentType());
            case UiResponse.Navigate navigate -> out.setStatusCode(303).putHeader("Location", navigate.url()).end();
            case UiResponse.Done done -> out.setStatusCode(204).end();
            case UiResponse.Json json -> text(out, 200, "application/json", mapper.writeValueAsString(json.value()));
            case UiResponse.File file -> {
                out.putHeader("Content-Type", readable(file.contentType()) ? file.contentType() : "application/octet-stream");
                out.putHeader("Content-Disposition", (file.attachment() ? "attachment" : "inline") + "; filename*=UTF-8''"
                        + URLEncoder.encode(file.name(), StandardCharsets.UTF_8).replace("+", "%20"));
                // The type is the one the endpoint named: a browser must not guess another from the bytes.
                out.putHeader("X-Content-Type-Options", "nosniff");
                if (file.size() > 0) out.putHeader("Content-Length", Long.toString(file.size()));
                else out.setChunked(true);
                try (var content = new ResponseStream(out)) {
                    if (file.size() != 0) file.content().writeTo(content);
                }
            }
            case UiResponse.Stream stream -> {
                out.setChunked(true).putHeader("Content-Type", "text/event-stream").putHeader("Cache-Control", "no-cache");
                if (stream.channelId() != null) out.putHeader("Sui-Stream-Channel", stream.channelId());
                if (stream.label() != null) out.putHeader("Sui-Stream-Label", stream.label());
                if (stream.returnHref() != null) out.putHeader("Sui-Stream-Return-Href", stream.returnHref());
                // Nothing to say yet, but the client waits for the headers: an empty write sends them.
                out.write(Buffer.buffer());
                stream.open().accept(new ResponseSink(out));
            }
        }
    }

    /** HTML for a browser loading the address, JSON for everything that does not name HTML first. */
    private static boolean wantsHtml(RoutingContext context) {
        String accept = context.request().getHeader("Accept");
        if (accept == null) return false;
        int html = accept.indexOf("text/html");
        int json = accept.indexOf("application/json");
        return html >= 0 && (json < 0 || html < json);
    }

    private static void text(HttpServerResponse out, int status, String contentType, String text) {
        out.setStatusCode(status).putHeader("Content-Type", contentType).end(text);
    }

    /** A status with its reason, plain text unless it names a type; with no reason, a status and nothing else. */
    private static void reason(HttpServerResponse out, int status, String message, String contentType) {
        if (message == null || message.isEmpty()) out.setStatusCode(status).end();
        else text(out, status, textType(contentType), message);
    }

    /** Whether a content type reads as {@code type/subtype}, with or without parameters. */
    private static boolean readable(String contentType) {
        return contentType != null && contentType.matches("[\\w!#$&^.+-]+/[\\w!#$&^.+*-]+\\s*(;.*)?");
    }

    /** The content type of a text answer: plain when it names none, and always UTF-8, which is what is written. */
    private static String textType(String contentType) {
        return (readable(contentType) ? contentType.split(";", 2)[0].strip() : "text/plain") + "; charset=utf-8";
    }

    private static String setCookie(UiResponse.Cookie cookie) {
        var header = new StringBuilder(cookie.name()).append('=').append(cookie.value())
                .append("; Path=").append(cookie.path() == null ? "/" : cookie.path());
        if (cookie.maxAge() != null) header.append("; Max-Age=").append(cookie.maxAge().toSeconds());
        if (cookie.httpOnly()) header.append("; HttpOnly");
        if (cookie.secure()) header.append("; Secure");
        if (cookie.sameSite() != null) header.append("; SameSite=").append(cookie.sameSite());
        return header.toString();
    }

    private static String media(RoutingContext context) {
        String contentType = context.request().getHeader("Content-Type");
        return contentType == null ? "" : contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
    }

    private static Map<String, List<String>> values(MultiMap values) {
        var all = new LinkedHashMap<String, List<String>>();
        values.names().forEach(name -> all.put(name, values.getAll(name)));
        return all;
    }

    // ── session ───────────────────────────────────────────────────────────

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
    private UiSession session(RoutingContext context) {
        var cookie = context.request().getCookie(SESSION_COOKIE);
        StoredSession known = fresh(cookie == null ? null : cookie.getValue());
        if (known != null) {
            known.lastUsed = System.nanoTime();
            return known.values;
        }
        return new UiSession() {
            private StoredSession created;

            private synchronized StoredSession stored() {
                if (created == null) {
                    sessions.values().removeIf(UiVertxMount.this::expired);
                    String id = UUID.randomUUID().toString();
                    created = new StoredSession();
                    sessions.put(id, created);
                    context.response().headers().add("Set-Cookie",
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

    // ── writing ───────────────────────────────────────────────────────────

    /** A file's bytes onto the response, each write waited for: the worker thread is the back pressure. */
    private static final class ResponseStream extends OutputStream {

        private final HttpServerResponse out;

        ResponseStream(HttpServerResponse out) {
            this.out = out;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int from, int length) throws IOException {
            if (length > 0) await(out.write(Buffer.buffer().appendBytes(bytes, from, length)));
        }

        @Override
        public void close() throws IOException {
            if (!out.ended()) await(out.end());
        }

        private static void await(io.vertx.core.Future<Void> written) throws IOException {
            try {
                written.toCompletionStage().toCompletableFuture().get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            } catch (ExecutionException e) {
                throw new IOException(e.getCause());
            }
        }
    }

    /** Writes events to the open response as server-sent events; from any thread. */
    private static final class ResponseSink implements UiEventSink {

        private final HttpServerResponse out;
        private final List<Runnable> whenClosed = new ArrayList<>();
        private boolean closed;

        ResponseSink(HttpServerResponse out) {
            this.out = out;
            out.closeHandler(clientGone -> close());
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
                if (!out.closed() && !out.ended()) {
                    out.write(frame);
                    return;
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
                if (!out.closed() && !out.ended()) out.end();
            }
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
