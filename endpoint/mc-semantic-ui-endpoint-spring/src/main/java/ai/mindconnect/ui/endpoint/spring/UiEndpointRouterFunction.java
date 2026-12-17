package ai.mindconnect.ui.endpoint.spring;

import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.UiSession;
import ai.mindconnect.ui.endpoint.UiUploadedFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.core.Ordered;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.support.StandardMultipartHttpServletRequest;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.util.WebUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Mounts every route of a {@link UiRouter} on Spring MVC, as one
 * {@link RouterFunction}. Declare the result as a bean (the auto-configuration
 * does) and the routes are served beside the application's controllers, behind
 * the same security filters and interceptors.
 *
 * <p>This is the only place that knows both sides: it reads a
 * {@link UiRequest} out of the servlet request and writes each kind of
 * {@link UiResponse} back as HTTP.
 */
public final class UiEndpointRouterFunction {

    private UiEndpointRouterFunction() {
    }

    public static RouterFunction<ServerResponse> of(UiRouter router) {
        return of(router, List.of());
    }

    /**
     * @return the routes as a router function; one that matches nothing when the router has no routes
     */
    public static RouterFunction<ServerResponse> of(UiRouter router, List<UiRequestCustomizer> customizers) {
        return of(router, customizers, null);
    }

    /**
     * @param mapper reads request bodies; the application's own, so that records are read the way its
     *               controllers read them. Null for the framework's default.
     */
    public static RouterFunction<ServerResponse> of(UiRouter router, List<UiRequestCustomizer> customizers,
                                                    ObjectMapper mapper) {
        RouterFunction<ServerResponse> all = request -> java.util.Optional.empty();
        // The first match wins here, so the more literal path goes first:
        // /agents/new must be asked before /agents/{name}.
        var routes = new ArrayList<>(router.routes());
        routes.sort(java.util.Comparator.comparingInt((UiRoute route) -> route.names().size()));
        for (UiRoute route : routes) {
            // Spring matches no trailing slash by itself; the router takes /x/ as /x.
            var path = route.path().equals("/") ? RequestPredicates.path("/")
                    : RequestPredicates.path(route.path()).or(RequestPredicates.path(route.path() + "/"));
            var predicate = RequestPredicates.method(HttpMethod.valueOf(route.method())).and(path);
            all = all.and(RouterFunctions.route(predicate,
                    request -> write(request, router.dispatch(read(route, request, customizers, mapper)))));
        }
        return all;
    }

    // ── request ───────────────────────────────────────────────────────────

    private static UiRequest read(UiRoute route, ServerRequest request, List<UiRequestCustomizer> customizers,
                                  ObjectMapper mapper) throws Exception {
        HttpServletRequest http = request.servletRequest();
        var builder = caller(UiRequest.of(route).path(request.pathVariables()), http, mapper);

        MediaType type = request.headers().contentType().orElse(null);
        if (type != null && type.isCompatibleWith(MediaType.MULTIPART_FORM_DATA)) {
            // Resolved lazily, the parts are read here, and an upload above the limit is refused here.
            try {
                builder.query(request.params());
                builder.fields(request.params());
                builder.uploads(uploads(request));
            } catch (MaxUploadSizeExceededException tooLarge) {
                builder.query(query(http.getQueryString())).tooLarge(message(tooLarge));
            }
        } else if (type != null && type.isCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED)) {
            builder.fields(request.params());
        } else if (type != null && (type.isCompatibleWith(MediaType.APPLICATION_JSON)
                || type.getSubtype().endsWith("+json"))) {
            builder.json(request.body(String.class));
        }
        if (type == null || !type.isCompatibleWith(MediaType.MULTIPART_FORM_DATA)) builder.query(request.params());
        for (UiRequestCustomizer customizer : customizers) {
            customizer.customize(http, builder);
        }
        return builder.build();
    }

    /** What every request carries besides the path, the query and the body. */
    static UiRequest.Builder caller(UiRequest.Builder builder, HttpServletRequest http, ObjectMapper mapper) {
        var headers = new LinkedHashMap<String, List<String>>();
        for (String name : java.util.Collections.list(http.getHeaderNames())) {
            headers.put(name, java.util.Collections.list(http.getHeaders(name)));
        }
        // The server name, not the Host header: with forwarded headers trusted — Spring Boot's
        // server.forward-headers-strategy — it is the name the caller used in front of the proxy.
        return builder.headers(headers)
                .host(http.getServerName())
                .user(http.getUserPrincipal())
                .locale(http.getLocale())
                .session(new HttpUiSession(http))
                .mapper(mapper);
    }

    /** The query string's values, read without the servlet's parameters, which would read the body too. */
    private static Map<String, List<String>> query(String encoded) {
        var all = new LinkedHashMap<String, List<String>>();
        if (encoded == null || encoded.isEmpty()) return all;
        for (String pair : encoded.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String name = java.net.URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            String value = eq < 0 ? "" : java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            all.computeIfAbsent(name, n -> new ArrayList<>()).add(value);
        }
        return all;
    }

    private static String message(MaxUploadSizeExceededException tooLarge) {
        return tooLarge.getMaxUploadSize() > 0
                ? "The upload is larger than the " + tooLarge.getMaxUploadSize() + " bytes the server takes"
                : "The upload is larger than the server takes";
    }

    /**
     * Answers an upload that the servlet container refused as too large
     * before any route was chosen — Spring reads the parts of a multipart
     * request first unless it resolves them lazily — when it was sent to a
     * route of {@code router}: the route's handler is called with a request
     * whose body is {@link UiRequest.Builder#tooLarge too large}, through the
     * router's filters and {@code onError} mappings. A call to any other
     * address is left to the next resolver. Declare it as a bean (the
     * auto-configuration does).
     *
     * @param converters write pages and patches, as the router function's own do
     */
    public static HandlerExceptionResolver uploadLimit(UiRouter router, List<UiRequestCustomizer> customizers,
                                                       ObjectMapper mapper,
                                                       Supplier<List<HttpMessageConverter<?>>> converters) {
        return new UploadLimitResolver(router, customizers, mapper, converters);
    }

    private record UploadLimitResolver(UiRouter router, List<UiRequestCustomizer> customizers, ObjectMapper mapper,
                                       Supplier<List<HttpMessageConverter<?>>> converters)
            implements HandlerExceptionResolver, Ordered {

        @Override
        public ModelAndView resolveException(HttpServletRequest http, HttpServletResponse response, Object handler,
                                             Exception exception) {
            if (!(exception instanceof MaxUploadSizeExceededException tooLarge) || response.isCommitted()) return null;
            String path = http.getRequestURI().substring(http.getContextPath().length());
            var found = router.find(http.getMethod(), path);
            if (found.isEmpty()) return null;
            try {
                var builder = caller(found.get(), http, mapper).query(query(http.getQueryString()))
                        .tooLarge(message(tooLarge));
                for (UiRequestCustomizer customizer : customizers) {
                    customizer.customize(http, builder);
                }
                List<HttpMessageConverter<?>> writers = converters.get();
                write(ServerRequest.create(http, writers), router.dispatch(builder.build()))
                        .writeTo(http, response, () -> writers);
                return new ModelAndView();
            } catch (Exception unanswered) {
                return null;
            }
        }

        @Override
        public int getOrder() {
            // Before the resolvers of @ExceptionHandler methods: a route of the router is the router's to answer.
            return Ordered.HIGHEST_PRECEDENCE + 10;
        }
    }

    private static List<UiUploadedFile> uploads(ServerRequest request) {
        var files = new ArrayList<UiUploadedFile>();
        // Where a MultipartResolver has been at work (Spring Boot's default) the files are on
        // Spring's request. Without one the servlet's parts are read the same way, so that a
        // part above the container's limit is a MaxUploadSizeExceededException here too.
        var resolved = WebUtils.getNativeRequest(request.servletRequest(), MultipartHttpServletRequest.class);
        if (resolved == null) resolved = new StandardMultipartHttpServletRequest(request.servletRequest());
        resolved.getMultiFileMap().forEach((field, all) -> {
            for (MultipartFile file : all) {
                files.add(new UiUploadedFile(field, file.getOriginalFilename(), file.getContentType(),
                        file.getSize(), file::getInputStream));
            }
        });
        return files;
    }

    /**
     * The servlet session behind {@link UiSession}. It is created only when
     * the logic first asks for a value, so an endpoint that keeps no state
     * costs no session.
     */
    private record HttpUiSession(HttpServletRequest http) implements UiSession {

        @Override
        @SuppressWarnings("unchecked")
        public <T> T get(String key, Supplier<T> create) {
            HttpSession session = http.getSession(true);
            synchronized (WebUtils.getSessionMutex(session)) {
                Object value = session.getAttribute(key);
                if (value == null) {
                    value = create.get();
                    session.setAttribute(key, value);
                }
                return (T) value;
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T get(String key) {
            HttpSession session = http.getSession(false);
            return session == null ? null : (T) session.getAttribute(key);
        }

        @Override
        public void remove(String key) {
            HttpSession session = http.getSession(false);
            if (session != null) session.removeAttribute(key);
        }

        @Override
        public void put(String key, Object value) {
            if (value == null) remove(key);
            else http.getSession(true).setAttribute(key, value);
        }
    }

    // ── response ──────────────────────────────────────────────────────────

    static ServerResponse write(ServerRequest request, UiResponse response) throws Exception {
        return switch (response) {
            case UiResponse.WithHeaders with -> new HeaderResponse(write(request, with.response()), headers(with),
                    with.cookies());
            case UiResponse.Page page -> ServerResponse.ok()
                    .contentType(wantsHtml(request) ? MediaType.TEXT_HTML : MediaType.APPLICATION_JSON)
                    .body(page.page());
            case UiResponse.Patch patch -> ServerResponse.ok().contentType(MediaType.APPLICATION_JSON).body(patch.patch());
            case UiResponse.Text text -> text(text);
            case UiResponse.NotFound notFound -> text(HttpStatus.NOT_FOUND, notFound.message(), notFound.contentType());
            case UiResponse.TooLarge tooLarge -> text(HttpStatus.PAYLOAD_TOO_LARGE, tooLarge.message(), tooLarge.contentType());
            case UiResponse.Unavailable unavailable ->
                    text(HttpStatus.SERVICE_UNAVAILABLE, unavailable.message(), unavailable.contentType());
            case UiResponse.Failed failed -> text(HttpStatus.INTERNAL_SERVER_ERROR, failed.message(), failed.contentType());
            case UiResponse.Forbidden forbidden -> text(HttpStatus.FORBIDDEN, forbidden.message(), forbidden.contentType());
            case UiResponse.Unauthorized unauthorized ->
                    text(HttpStatus.UNAUTHORIZED, unauthorized.message(), unauthorized.contentType());
            case UiResponse.Invalid invalid -> text(HttpStatus.BAD_REQUEST, invalid.message(), invalid.contentType());
            // 303, so the browser and fetch() follow with a GET whatever the verb was.
            case UiResponse.Navigate navigate -> ServerResponse.seeOther(URI.create(navigate.url())).build();
            case UiResponse.Done done -> ServerResponse.noContent().build();
            case UiResponse.Json json -> json.value() == null
                    ? ServerResponse.ok().contentType(MediaType.APPLICATION_JSON).build((http, out) -> {
                        out.getOutputStream().write("null".getBytes(StandardCharsets.UTF_8));
                        return null;
                    })
                    : ServerResponse.ok().contentType(MediaType.APPLICATION_JSON).body(json.value());
            case UiResponse.File file -> file(file);
            case UiResponse.Stream stream -> new StreamResponse(stream);
        };
    }

    /**
     * Whether the client would rather have the page as HTML than as JSON: a
     * browser loading the address, as opposed to the SPA fetching it. Router
     * functions do not negotiate this themselves, so it is decided here, by
     * whichever of the two the Accept header names first. HTML is rendered by
     * {@code UiPageHtmlMessageConverter}; without it Spring answers 406.
     */
    private static boolean wantsHtml(ServerRequest request) {
        var accepted = new ArrayList<>(request.headers().accept());
        org.springframework.util.MimeTypeUtils.sortBySpecificity(accepted);
        for (MediaType type : accepted) {
            if (type.isWildcardType()) continue;
            if (type.isCompatibleWith(MediaType.TEXT_HTML)) return true;
            if (type.isCompatibleWith(MediaType.APPLICATION_JSON)) return false;
        }
        return false;
    }

    /** A status with its reason, plain text unless it names a type; with no reason, a status and nothing else. */
    private static ServerResponse text(HttpStatus status, String message, String contentType) {
        if (message == null || message.isEmpty()) return ServerResponse.status(status).build();
        MediaType type = mediaType(contentType, MediaType.TEXT_PLAIN);
        if (type.getCharset() == null) type = new MediaType(type, StandardCharsets.UTF_8);
        byte[] bytes = message.getBytes(type.getCharset());
        return ServerResponse.status(status).contentType(type).contentLength(bytes.length).build((http, out) -> {
            out.getOutputStream().write(bytes);
            return null;
        });
    }

    private static ServerResponse file(UiResponse.File file) throws Exception {
        var disposition = file.attachment() ? ContentDisposition.attachment() : ContentDisposition.inline();
        var builder = ServerResponse.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        disposition.filename(file.name(), StandardCharsets.UTF_8).build().toString())
                // The type is the one the endpoint named: a browser must not guess another from the bytes.
                .header("X-Content-Type-Options", "nosniff")
                .contentType(mediaType(file.contentType(), MediaType.APPLICATION_OCTET_STREAM));
        if (file.size() >= 0) builder.contentLength(file.size());
        // Copied straight to the response: no message converter has to be configured for it.
        return builder.build((request, response) -> {
            file.content().writeTo(response.getOutputStream());
            return null;
        });
    }

    private static ServerResponse text(UiResponse.Text text) {
        MediaType type = mediaType(text.contentType(), MediaType.TEXT_PLAIN);
        if (type.getCharset() == null) type = new MediaType(type, StandardCharsets.UTF_8);
        byte[] bytes = (text.text() == null ? "" : text.text()).getBytes(type.getCharset());
        return ServerResponse.ok().contentType(type).contentLength(bytes.length).build((request, response) -> {
            response.getOutputStream().write(bytes);
            return null;
        });
    }

    /** The media type a response names; {@code fallback} when it names none, or one that cannot be read. */
    private static MediaType mediaType(String contentType, MediaType fallback) {
        if (contentType == null || contentType.isBlank()) return fallback;
        try {
            return MediaType.parseMediaType(contentType);
        } catch (IllegalArgumentException unreadable) {
            return fallback;
        }
    }

    /** The headers of an answer as HTTP has them: {@code caching} as {@code Cache-Control}, unless one is given. */
    private static Map<String, String> headers(UiResponse.WithHeaders with) {
        var headers = new java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        headers.putAll(with.headers());
        if (with.caching() != null && !headers.containsKey(HttpHeaders.CACHE_CONTROL)) {
            headers.put(HttpHeaders.CACHE_CONTROL, (with.caching().forEveryone() ? "public" : "private")
                    + ", max-age=" + with.caching().duration().toSeconds());
        }
        return headers;
    }

    /**
     * A cookie as its {@code Set-Cookie} header: for the whole application
     * unless it names a path, and secure when it says so or the call came over
     * an encrypted connection.
     */
    private static String setCookie(UiResponse.Cookie cookie, HttpServletRequest request) {
        String root = request.getContextPath().isEmpty() ? "/" : request.getContextPath();
        var header = org.springframework.http.ResponseCookie.from(cookie.name(), cookie.value())
                .path(cookie.path() == null ? root : cookie.path())
                .httpOnly(cookie.httpOnly())
                .secure(cookie.secure() || request.isSecure())
                .sameSite(cookie.sameSite());
        if (cookie.maxAge() != null) header.maxAge(cookie.maxAge());
        return header.build().toString();
    }

    /**
     * Another response with headers of the endpoint's. They are set first, and
     * the same names set by the response are then dropped, so the endpoint's
     * win.
     */
    private static final class HeaderResponse implements ServerResponse {

        private final ServerResponse response;
        private final Map<String, String> headers;
        private final List<UiResponse.Cookie> cookies;

        HeaderResponse(ServerResponse response, Map<String, String> headers, List<UiResponse.Cookie> cookies) {
            this.response = response;
            this.headers = headers;
            this.cookies = cookies;
        }

        @Override
        public HttpStatusCode statusCode() {
            return response.statusCode();
        }

        @Override
        @SuppressWarnings("removal")
        public int rawStatusCode() {
            return response.statusCode().value();
        }

        @Override
        public HttpHeaders headers() {
            var all = new HttpHeaders();
            all.putAll(response.headers());
            headers.forEach(all::set);
            return all;
        }

        @Override
        public MultiValueMap<String, jakarta.servlet.http.Cookie> cookies() {
            return response.cookies();
        }

        @Override
        public ModelAndView writeTo(HttpServletRequest request, HttpServletResponse servletResponse, Context context)
                throws jakarta.servlet.ServletException, java.io.IOException {
            headers.forEach(servletResponse::setHeader);
            for (UiResponse.Cookie cookie : cookies) servletResponse.addHeader(HttpHeaders.SET_COOKIE, setCookie(cookie, request));
            return response.writeTo(request, new HttpServletResponseWrapper(servletResponse) {
                @Override
                public void setHeader(String name, String value) {
                    if (!headers.containsKey(name)) super.setHeader(name, value);
                }

                @Override
                public void addHeader(String name, String value) {
                    if (!headers.containsKey(name)) super.addHeader(name, value);
                }

                @Override
                public void setContentType(String type) {
                    if (!headers.containsKey(HttpHeaders.CONTENT_TYPE)) super.setContentType(type);
                }
            }, context);
        }
    }

    /**
     * A stream as server-sent events. Spring's own SSE response does the
     * asynchronous part; this adds the headers the client reads the stream's
     * identity from, which that response has no place for.
     */
    private static final class StreamResponse implements ServerResponse {

        private final UiResponse.Stream stream;
        private final ServerResponse sse;

        StreamResponse(UiResponse.Stream stream) {
            this.stream = stream;
            // Zero: no timeout. A stream ends when one side says so, not when a clock does.
            this.sse = ServerResponse.sse(builder -> {
                var sink = new SseSink(builder);
                // Spring holds the response headers back until something is written. A client
                // waits for them to know the stream has started, and they carry the channel id,
                // so a first sign of life goes out at once instead of with the first event.
                sink.heartbeat();
                stream.open().accept(sink);
            }, Duration.ZERO);
        }

        @Override
        public HttpStatusCode statusCode() {
            return sse.statusCode();
        }

        @Override
        @SuppressWarnings("removal")
        public int rawStatusCode() {
            return sse.statusCode().value();
        }

        @Override
        public HttpHeaders headers() {
            return sse.headers();
        }

        @Override
        public MultiValueMap<String, jakarta.servlet.http.Cookie> cookies() {
            return sse.cookies();
        }

        @Override
        public ModelAndView writeTo(HttpServletRequest request, HttpServletResponse response, Context context)
                throws jakarta.servlet.ServletException, java.io.IOException {
            header(response, "Sui-Stream-Channel", stream.channelId());
            header(response, "Sui-Stream-Label", stream.label());
            header(response, "Sui-Stream-Return-Href", stream.returnHref());
            return sse.writeTo(request, response, context);
        }

        private static void header(HttpServletResponse response, String name, String value) {
            if (value != null) response.setHeader(name, value);
        }
    }

    /** {@link UiEventSink} over Spring's SSE builder; one event at a time, from any thread. */
    private static final class SseSink implements UiEventSink {

        private final ServerResponse.SseBuilder sse;
        private final List<Runnable> whenClosed = new ArrayList<>();
        private boolean closed;

        SseSink(ServerResponse.SseBuilder sse) {
            this.sse = sse;
            sse.onComplete(this::closed);
            sse.onError(error -> closed());
            sse.onTimeout(this::closed);
        }

        @Override
        public void send(String event, Object data) {
            write(event, null, data);
        }

        @Override
        public void send(String event, long id, Object data) {
            write(event, id, data);
        }

        private synchronized void write(String event, Long id, Object data) {
            if (closed) return;
            try {
                if (event != null) sse.event(event);
                if (id != null) sse.id(Long.toString(id));
                sse.data(UiEventSink.text(data));
            } catch (Exception clientGone) {
                closed();
            }
        }

        @Override
        public synchronized void heartbeat() {
            if (closed) return;
            try {
                sse.comment("heartbeat");
                sse.send();
            } catch (Exception clientGone) {
                closed();
            }
        }

        @Override
        public void close() {
            synchronized (this) {
                if (closed) return;
            }
            try {
                sse.complete();
            } catch (Exception alreadyOver) {
                // nothing left to end
            }
            closed();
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

        private void closed() {
            List<Runnable> callbacks;
            synchronized (this) {
                if (closed) return;
                closed = true;
                callbacks = List.copyOf(whenClosed);
                whenClosed.clear();
            }
            callbacks.forEach(Runnable::run);
        }
    }
}
