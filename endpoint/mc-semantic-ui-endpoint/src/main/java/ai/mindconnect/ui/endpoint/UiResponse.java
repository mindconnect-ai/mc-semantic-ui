package ai.mindconnect.ui.endpoint;

import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * What an endpoint answers with. It names the outcome, not how it travels: no
 * status codes, no header names. Each transport translates.
 *
 * <p>Where a transport has headers and a caller needs one — an {@code ETag}, a
 * {@code Content-Security-Policy} — {@link #withHeader} adds it to any answer,
 * {@link #withCookie} sets a cookie, and {@link #cacheFor} and
 * {@link #cacheForEveryone} say how long the answer may be kept. They put the
 * answer in a {@link WithHeaders}, which only whoever dispatches sees: a
 * filter gets the answer without it, and the router puts the headers back
 * around whatever the filter answers. A transport without headers ignores them.
 *
 * <p>A refusal — {@link NotFound}, {@link Forbidden} and the others — says why
 * in plain text, or in a document of its own when it names a content type:
 * {@code UiResponse.forbidden(html, "text/html")}.
 */
public sealed interface UiResponse {

    /**
     * This answer with a header the transport sends along; a later header of
     * the same name, in any case, replaces an earlier one. Headers given here
     * win over those the transport sets for the kind of answer.
     */
    default UiResponse withHeader(String name, String value) {
        return new WithHeaders(this, Map.of(name, value), List.of(), null);
    }

    /** This answer with a cookie for the caller to keep; a later cookie of the same name replaces an earlier one. */
    default UiResponse withCookie(Cookie cookie) {
        return new WithHeaders(this, Map.of(), List.of(cookie), null);
    }

    /**
     * This answer with a cookie that is kept for {@code maxAge} — zero removes
     * it —, hidden from scripts, {@code SameSite=Lax}, for the whole application.
     */
    default UiResponse withCookie(String name, String value, Duration maxAge) {
        return withCookie(Cookie.of(name, value).withMaxAge(maxAge));
    }

    /**
     * This answer, which the caller may keep for {@code duration} and only
     * for itself: {@code Cache-Control: private, max-age=…} on the web. An
     * explicit {@code Cache-Control} {@link #withHeader header} wins.
     * {@code cacheFor(Duration.ZERO)} means: do not keep it.
     */
    default UiResponse cacheFor(Duration duration) {
        return new WithHeaders(this, Map.of(), List.of(), new Caching(duration, false));
    }

    /**
     * This answer, which anybody may keep for {@code duration}, a cache shared
     * by many callers included: {@code Cache-Control: public, max-age=…} on the
     * web. Only for what is the same whoever asks — a stylesheet, an icon —,
     * never for what depends on the caller.
     */
    default UiResponse cacheForEveryone(Duration duration) {
        return new WithHeaders(this, Map.of(), List.of(), new Caching(duration, true));
    }

    /**
     * How long an answer may be kept.
     *
     * @param forEveryone a cache shared by many callers may keep it too, not only the caller
     */
    record Caching(Duration duration, boolean forEveryone) {

        public Caching {
            Objects.requireNonNull(duration, "duration");
            if (duration.isNegative()) throw new IllegalArgumentException("caching duration is negative: " + duration);
        }
    }

    /**
     * A cookie the caller keeps and sends back with later calls, where
     * {@link UiRequest#cookie} reads it. A transport marks it secure by itself
     * when the call came over an encrypted connection.
     *
     * @param maxAge   how long it is kept; zero removes it, null keeps it until the browser closes
     * @param httpOnly hidden from the page's scripts
     * @param secure   sent over encrypted connections only, whatever the call came over
     * @param sameSite {@code Strict}, {@code Lax} or {@code None}; null leaves it to the browser
     * @param path     where it is sent; null for the whole application
     */
    record Cookie(String name, String value, Duration maxAge, boolean httpOnly, boolean secure, String sameSite,
                  String path) {

        public Cookie {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(value, "value");
            if (maxAge != null && maxAge.isNegative()) throw new IllegalArgumentException("maxAge is negative: " + maxAge);
        }

        /** A cookie for the whole application until the browser closes, hidden from scripts, {@code SameSite=Lax}. */
        public static Cookie of(String name, String value) {
            return new Cookie(name, value, null, true, false, "Lax", null);
        }

        public Cookie withMaxAge(Duration maxAge) {
            return new Cookie(name, value, maxAge, httpOnly, secure, sameSite, path);
        }

        public Cookie withHttpOnly(boolean httpOnly) {
            return new Cookie(name, value, maxAge, httpOnly, secure, sameSite, path);
        }

        public Cookie withSecure(boolean secure) {
            return new Cookie(name, value, maxAge, httpOnly, secure, sameSite, path);
        }

        public Cookie withSameSite(String sameSite) {
            return new Cookie(name, value, maxAge, httpOnly, secure, sameSite, path);
        }

        public Cookie withPath(String path) {
            return new Cookie(name, value, maxAge, httpOnly, secure, sameSite, path);
        }
    }

    /**
     * An answer with what the transport sends beside it.
     *
     * @param headers  by name, compared without case
     * @param cookies  one per name, the one given last winning
     * @param caching  how long the answer may be kept, or null to leave that unsaid
     */
    record WithHeaders(UiResponse response, Map<String, String> headers, List<Cookie> cookies, Caching caching)
            implements UiResponse {

        public WithHeaders {
            Objects.requireNonNull(response, "response");
            var all = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
            var jar = new LinkedHashMap<String, Cookie>();
            if (response instanceof WithHeaders inner) {
                all.putAll(inner.headers);
                inner.cookies.forEach(cookie -> jar.put(cookie.name(), cookie));
                if (caching == null) caching = inner.caching;
                response = inner.response;
            }
            headers.forEach((name, value) -> {
                all.remove(Objects.requireNonNull(name, "name"));
                all.put(name, Objects.requireNonNull(value, name));
            });
            cookies.forEach(cookie -> {
                jar.remove(cookie.name());
                jar.put(cookie.name(), cookie);
            });
            headers = Collections.unmodifiableMap(all);
            cookies = List.copyOf(jar.values());
        }
    }

    /** A whole page. */
    record Page(UiPage page) implements UiResponse {
    }

    /** Changes to the page the user is looking at. */
    record Patch(UiPatch patch) implements UiResponse {
    }

    /**
     * Text that is not a page: markdown, CSV, a log.
     *
     * @param contentType media type, or null for {@code text/plain}
     */
    record Text(String text, String contentType) implements UiResponse {
    }

    /**
     * What was asked for does not exist.
     *
     * @param message what is missing, for whoever made the call; may be null
     * @param contentType what the message is written in — {@code text/html} for a page of its own —,
     *                    or null for plain text
     */
    record NotFound(String message, String contentType) implements UiResponse {

        public NotFound(String message) {
            this(message, null);
        }
    }

    /**
     * The user may not do this.
     *
     * @param message why not, for the user; may be null
     * @param contentType what the message is written in — {@code text/html} for a page of its own —,
     *                    or null for plain text
     */
    record Forbidden(String message, String contentType) implements UiResponse {

        public Forbidden(String message) {
            this(message, null);
        }
    }

    /**
     * Nobody is signed in, and this needs somebody.
     *
     * @param message how to sign in, for whoever made the call; may be null
     * @param contentType what the message is written in — {@code text/html} for a page of its own —,
     *                    or null for plain text
     */
    record Unauthorized(String message, String contentType) implements UiResponse {

        public Unauthorized(String message) {
            this(message, null);
        }
    }

    /**
     * What was sent cannot be used: a body that is not what the endpoint
     * reads, a value that is missing. For mistakes in the call itself — what
     * a user typed wrong is better answered with a {@link Patch} that marks
     * the field.
     *
     * @param message what is wrong, for whoever made the call; may be null
     * @param contentType what the message is written in — {@code text/html} for a page of its own —,
     *                    or null for plain text
     */
    record Invalid(String message, String contentType) implements UiResponse {

        public Invalid(String message) {
            this(message, null);
        }
    }

    /**
     * What was sent, or what was asked for, is more than the endpoint takes
     * or gives.
     *
     * @param message what is too large, for whoever made the call; may be null
     * @param contentType what the message is written in — {@code text/html} for a page of its own —,
     *                    or null for plain text
     */
    record TooLarge(String message, String contentType) implements UiResponse {

        public TooLarge(String message) {
            this(message, null);
        }
    }

    /**
     * The endpoint cannot answer now, though the call was right: something it
     * needs is switched off or not reachable.
     *
     * @param message what is missing; may be null
     * @param contentType what the message is written in — {@code text/html} for a page of its own —,
     *                    or null for plain text
     */
    record Unavailable(String message, String contentType) implements UiResponse {

        public Unavailable(String message) {
            this(message, null);
        }
    }

    /**
     * The endpoint tried and did not manage. For a failure the endpoint
     * itself reports; one it does not expect is simply thrown.
     *
     * @param message what went wrong; may be null
     * @param contentType what the message is written in — {@code text/html} for a page of its own —,
     *                    or null for plain text
     */
    record Failed(String message, String contentType) implements UiResponse {

        public Failed(String message) {
            this(message, null);
        }
    }

    /** Continue at another address; the client loads it with a GET. */
    record Navigate(String url) implements UiResponse {
    }

    /** Done, and there is nothing to show for it: a stream cancelled, a mark removed. */
    record Done() implements UiResponse {
    }

    /**
     * Data for a script rather than a screen: a list, a record, a single
     * node — written as JSON as it is, without the page or patch around it.
     *
     * @param value what is written; a {@code UiNode} is written as the node's JSON
     */
    record Json(Object value) implements UiResponse {
    }

    /**
     * A file: for the user to keep, or — {@link #inline} — for the browser to
     * show.
     *
     * @param contentType media type, or null for plain bytes; one that cannot be read counts as null
     * @param size        length in bytes, or -1 when unknown
     * @param attachment  saved by the browser rather than shown
     */
    record File(String name, String contentType, long size, UiContent content, boolean attachment) implements UiResponse {

        /** The same file, for the browser to show in place: an image, a PDF. */
        public File inline() {
            return new File(name, contentType, size, content, false);
        }
    }

    /**
     * A stream of events that outlives the call.
     *
     * @param channelId  what the client knows the stream by, or null to let it pick
     * @param label      shown while the stream runs, or null
     * @param returnHref the page the stream belongs to, or null
     * @param open       called once the stream is open, with the sink to send to. It must
     *                   come back quickly: hand the sink to whatever produces the events and
     *                   send from there
     */
    record Stream(String channelId, String label, String returnHref,
                  Consumer<UiEventSink> open) implements UiResponse {
    }

    static UiResponse page(UiPage page) {
        return new Page(page);
    }

    /** The page, or {@link #notFound()} when there is none. */
    static UiResponse page(Optional<UiPage> page) {
        return page.<UiResponse>map(Page::new).orElseGet(UiResponse::notFound);
    }

    static UiResponse patch(UiPatch patch) {
        return new Patch(patch);
    }

    /** Text as {@code text/plain}. */
    static UiResponse text(String text) {
        return new Text(text, null);
    }

    static UiResponse text(String text, String contentType) {
        return new Text(text, contentType);
    }

    /** A document of the application's own rather than a page of the framework: {@code text/html}. */
    static UiResponse html(String html) {
        return new Text(html, "text/html");
    }

    static UiResponse notFound() {
        return new NotFound(null);
    }

    static UiResponse notFound(String message) {
        return new NotFound(message);
    }

    /** Nothing is here, said in {@code message} of {@code contentType}: a page of its own, say. */
    static UiResponse notFound(String message, String contentType) {
        return new NotFound(message, contentType);
    }

    static UiResponse forbidden() {
        return new Forbidden(null);
    }

    static UiResponse forbidden(String message) {
        return new Forbidden(message);
    }

    /** The user may not do this, said in {@code message} of {@code contentType}: a page of its own, say. */
    static UiResponse forbidden(String message, String contentType) {
        return new Forbidden(message, contentType);
    }

    static UiResponse unauthorized() {
        return new Unauthorized(null);
    }

    static UiResponse unauthorized(String message) {
        return new Unauthorized(message);
    }

    /** Nobody is signed in, said in {@code message} of {@code contentType}: a page of its own, say. */
    static UiResponse unauthorized(String message, String contentType) {
        return new Unauthorized(message, contentType);
    }

    static UiResponse invalid() {
        return new Invalid(null);
    }

    static UiResponse invalid(String message) {
        return new Invalid(message);
    }

    /** What was sent cannot be used, said in {@code message} of {@code contentType}: a page of its own, say. */
    static UiResponse invalid(String message, String contentType) {
        return new Invalid(message, contentType);
    }

    static UiResponse tooLarge() {
        return new TooLarge(null);
    }

    static UiResponse tooLarge(String message) {
        return new TooLarge(message);
    }

    /** More than is taken or given, said in {@code message} of {@code contentType}: a page of its own, say. */
    static UiResponse tooLarge(String message, String contentType) {
        return new TooLarge(message, contentType);
    }

    static UiResponse unavailable() {
        return new Unavailable(null);
    }

    static UiResponse unavailable(String message) {
        return new Unavailable(message);
    }

    /** Not now, said in {@code message} of {@code contentType}: a page of its own, say. */
    static UiResponse unavailable(String message, String contentType) {
        return new Unavailable(message, contentType);
    }

    static UiResponse failed() {
        return new Failed(null);
    }

    static UiResponse failed(String message) {
        return new Failed(message);
    }

    /** It did not work, said in {@code message} of {@code contentType}: a page of its own, say. */
    static UiResponse failed(String message, String contentType) {
        return new Failed(message, contentType);
    }

    static UiResponse navigate(String url) {
        return new Navigate(url);
    }

    static UiResponse done() {
        return new Done();
    }

    static UiResponse json(Object value) {
        return new Json(value);
    }

    static File file(String name, String contentType, long size, UiContent content) {
        return new File(name, contentType, size, content, true);
    }

    /**
     * A file that is made while it is sent — an archive, an export — so its
     * size is not known. Once the first byte is out the answer cannot change
     * any more: decide before returning this whether there is anything to
     * send, and answer {@link #notFound(String)} or {@link #tooLarge} instead.
     */
    static File file(String name, String contentType, UiContent.Writer writer) {
        return new File(name, contentType, -1, UiContent.written(writer), true);
    }

    /** A file on disk, under its own name. */
    static File file(Path file, String contentType) {
        long size;
        try {
            size = Files.size(file);
        } catch (java.io.IOException e) {
            size = -1;
        }
        return new File(file.getFileName().toString(), contentType, size, () -> Files.newInputStream(file), true);
    }

    static UiResponse stream(String channelId, String label, String returnHref, Consumer<UiEventSink> open) {
        return new Stream(channelId, label, returnHref, open);
    }

    static UiResponse stream(Consumer<UiEventSink> open) {
        return new Stream(null, null, null, open);
    }
}
