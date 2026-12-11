package ai.mindconnect.ui.endpoint;

import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * What an endpoint answers with. It names the outcome, not how it travels: no
 * status codes, no header names. Each transport translates.
 */
public sealed interface UiResponse {

    /** A whole page. */
    record Page(UiPage page) implements UiResponse {
    }

    /** Changes to the page the user is looking at. */
    record Patch(UiPatch patch) implements UiResponse {
    }

    /** What was asked for does not exist. */
    record NotFound() implements UiResponse {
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

    /** Continue at another address; the client loads it with a GET. */
    record Navigate(String url) implements UiResponse {
    }

    /**
     * A file for the user to keep.
     *
     * @param contentType media type, or null for plain bytes
     * @param size        length in bytes, or -1 when unknown
     */
    record File(String name, String contentType, long size, UiContent content) implements UiResponse {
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

    static UiResponse notFound() {
        return new NotFound();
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

    static UiResponse file(String name, String contentType, long size, UiContent content) {
        return new File(name, contentType, size, content);
    }

    /** A file on disk, under its own name. */
    static UiResponse file(Path file, String contentType) {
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
