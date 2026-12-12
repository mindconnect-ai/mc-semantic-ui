package ai.mindconnect.ui.endpoint;

import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * What an endpoint answers with. It names the outcome, not how it travels: no
 * status codes, no header names. Each transport translates.
 *
 * <p>Where a transport has headers and a caller needs one — an {@code ETag}, a
 * {@code Content-Security-Policy} — {@link #withHeader} adds it to any answer,
 * and {@link #cacheFor} says how long the answer may be kept. Both put the
 * answer in a {@link WithHeaders}; a filter that looks into an answer reaches
 * through it with {@link #map}. A transport without headers ignores them.
 */
public sealed interface UiResponse {

    /**
     * This answer with a header the transport sends along; a later header of
     * the same name, in any case, replaces an earlier one. Headers given here
     * win over those the transport sets for the kind of answer.
     */
    default UiResponse withHeader(String name, String value) {
        return new WithHeaders(this, Map.of(name, value), null);
    }

    /**
     * This answer, which the caller may keep for {@code duration} and only
     * for itself: {@code Cache-Control: private, max-age=…} on the web. An
     * explicit {@code Cache-Control} {@link #withHeader header} wins.
     */
    default UiResponse cacheFor(Duration duration) {
        return new WithHeaders(this, Map.of(), duration);
    }

    /**
     * {@code change} applied to what this answer carries, with headers kept:
     * for a filter that replaces a page by the page in a layout.
     */
    default UiResponse map(UnaryOperator<UiResponse> change) {
        return change.apply(this);
    }

    /**
     * An answer with what the transport sends beside it.
     *
     * @param headers  by name, compared without case
     * @param cacheFor how long the caller may keep the answer, or null to leave that unsaid
     */
    record WithHeaders(UiResponse response, Map<String, String> headers, Duration cacheFor) implements UiResponse {

        public WithHeaders {
            Objects.requireNonNull(response, "response");
            if (cacheFor != null && cacheFor.isNegative()) throw new IllegalArgumentException("cacheFor is negative: " + cacheFor);
            var all = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
            if (response instanceof WithHeaders inner) {
                all.putAll(inner.headers);
                if (cacheFor == null) cacheFor = inner.cacheFor;
                response = inner.response;
            }
            headers.forEach((name, value) -> {
                all.remove(Objects.requireNonNull(name, "name"));
                all.put(name, Objects.requireNonNull(value, name));
            });
            headers = Collections.unmodifiableMap(all);
        }

        @Override
        public UiResponse map(UnaryOperator<UiResponse> change) {
            return new WithHeaders(change.apply(response), headers, cacheFor);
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
     */
    record NotFound(String message) implements UiResponse {

        public NotFound() {
            this(null);
        }
    }

    /**
     * The user may not do this.
     *
     * @param message why not, for the user; may be null
     */
    record Forbidden(String message) implements UiResponse {
    }

    /** Nobody is signed in, and this needs somebody. */
    record Unauthorized() implements UiResponse {
    }

    /**
     * What was sent cannot be used: a body that is not what the endpoint
     * reads, a value that is missing. For mistakes in the call itself — what
     * a user typed wrong is better answered with a {@link Patch} that marks
     * the field.
     *
     * @param message what is wrong, for whoever made the call
     */
    record Invalid(String message) implements UiResponse {
    }

    /**
     * What was sent, or what was asked for, is more than the endpoint takes
     * or gives.
     *
     * @param message what is too large, for whoever made the call; may be null
     */
    record TooLarge(String message) implements UiResponse {
    }

    /**
     * The endpoint cannot answer now, though the call was right: something it
     * needs is switched off or not reachable.
     *
     * @param message what is missing; may be null
     */
    record Unavailable(String message) implements UiResponse {
    }

    /**
     * The endpoint tried and did not manage. For a failure the endpoint
     * itself reports; one it does not expect is simply thrown.
     *
     * @param message what went wrong; may be null
     */
    record Failed(String message) implements UiResponse {
    }

    /** Continue at another address; the client loads it with a GET. */
    record Navigate(String url) implements UiResponse {
    }

    /** Done, and there is nothing to show for it: a stream cancelled, a mark removed. */
    record NoContent() implements UiResponse {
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

        public File(String name, String contentType, long size, UiContent content) {
            this(name, contentType, size, content, true);
        }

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
        return page.<UiResponse>map(Page::new).orElseGet(NotFound::new);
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

    static UiResponse notFound() {
        return new NotFound();
    }

    static UiResponse notFound(String message) {
        return new NotFound(message);
    }

    static UiResponse tooLarge(String message) {
        return new TooLarge(message);
    }

    static UiResponse unavailable(String message) {
        return new Unavailable(message);
    }

    static UiResponse failed(String message) {
        return new Failed(message);
    }

    static UiResponse forbidden() {
        return new Forbidden(null);
    }

    static UiResponse forbidden(String message) {
        return new Forbidden(message);
    }

    static UiResponse unauthorized() {
        return new Unauthorized();
    }

    static UiResponse invalid(String message) {
        return new Invalid(message);
    }

    static UiResponse navigate(String url) {
        return new Navigate(url);
    }

    static UiResponse noContent() {
        return new NoContent();
    }

    static UiResponse json(Object value) {
        return new Json(value);
    }

    static File file(String name, String contentType, long size, UiContent content) {
        return new File(name, contentType, size, content);
    }

    /**
     * A file that is made while it is sent — an archive, an export — so its
     * size is not known. Once the first byte is out the answer cannot change
     * any more: decide before returning this whether there is anything to
     * send, and answer {@link #notFound(String)} or {@link #tooLarge} instead.
     */
    static File file(String name, String contentType, UiContent.Writer writer) {
        return new File(name, contentType, -1, UiContent.written(writer));
    }

    /** A file on disk, under its own name. */
    static File file(Path file, String contentType) {
        long size;
        try {
            size = Files.size(file);
        } catch (java.io.IOException e) {
            size = -1;
        }
        return new File(file.getFileName().toString(), contentType, size, () -> Files.newInputStream(file));
    }

    static UiResponse stream(String channelId, String label, String returnHref, Consumer<UiEventSink> open) {
        return new Stream(channelId, label, returnHref, open);
    }

    static UiResponse stream(Consumer<UiEventSink> open) {
        return new Stream(null, null, null, open);
    }
}
