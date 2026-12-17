package ai.mindconnect.ui.endpoint;

import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiTrigger;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Where a stream's events go: server-sent events on the web, a direct call in
 * a rich client. The application keeps the sink and sends from its own
 * threads; implementations are safe to call from any of them.
 */
public interface UiEventSink {

    /** Sends one event. A {@code String} goes out as it is, anything else as JSON. */
    void send(String event, Object data);

    /** As {@link #send(String, Object)}, with the event's sequence number so a client can resume after it. */
    void send(String event, long id, Object data);

    /**
     * Sends changes to the page, as the event every Semantic UI client applies
     * by itself: no handler has to be registered for it.
     */
    default void patch(UiPatch patch) {
        send(PATCH_EVENT, patch);
    }

    /**
     * Asks the client to fire {@code trigger} as if the page had, with the
     * page's request headers and its answer applied as usual: the way to say
     * "fetch what changed" when the server knows that something did but not
     * what the page should show. The browser client fires it by itself.
     */
    default void trigger(UiTrigger trigger) {
        send(TRIGGER_EVENT, trigger);
    }

    /**
     * Says that the work is finished although the stream stays open, as a
     * chat's does between turns: the client stops showing it as running.
     * {@link #close()} ends the stream itself.
     */
    default void done() {
        send(DONE_EVENT, "");
    }

    /** The event a client applies as a {@link UiPatch}. */
    String PATCH_EVENT = "patch";

    /** The event that tells a client the work is finished. */
    String DONE_EVENT = "done";

    /** The event a client fires as a {@link UiTrigger}. */
    String TRIGGER_EVENT = "trigger";

    /**
     * Tells the client the stream is still alive although there is nothing to
     * say. A browser takes a stream that stays silent for a minute to be dead
     * and drops it, so whatever produces the events calls this while it is
     * quiet — every 15 to 30 seconds is plenty. On the web it is a comment
     * line no handler sees; where there is no connection to lose it does
     * nothing.
     */
    void heartbeat();

    /** Ends the stream. Sending after this does nothing. */
    void close();

    /** Runs {@code whenClosed} once the stream is over, whichever side ended it. */
    void onClose(Runnable whenClosed);

    /**
     * One event in the server-sent-events wire format, for adapters that write
     * the stream themselves.
     *
     * @param id sequence number, or null for none
     */
    static String frame(String event, Long id, Object data) {
        var frame = new StringBuilder();
        if (event != null) frame.append("event: ").append(event).append('\n');
        if (id != null) frame.append("id: ").append(id).append('\n');
        for (String line : text(data).split("\n", -1)) {
            frame.append("data: ").append(line).append('\n');
        }
        return frame.append('\n').toString();
    }

    /** A heartbeat in the server-sent-events wire format: a comment, which clients skip. */
    String HEARTBEAT_FRAME = ": heartbeat\n\n";

    /** The text an event's data travels as: a {@code String} as it is, anything else as JSON. */
    static String text(Object data) {
        if (data == null) return "";
        if (data instanceof String s) return s;
        try {
            return Json.MAPPER.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalArgumentException("Event data cannot be written as JSON: " + data.getClass().getName(), e);
        }
    }

    /** Holder, so the mapper is built once and only if an event needs it. */
    final class Json {
        private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

        private Json() {
        }
    }
}
