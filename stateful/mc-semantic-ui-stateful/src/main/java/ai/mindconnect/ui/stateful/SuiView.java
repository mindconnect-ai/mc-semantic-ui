package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiToast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * A server-side stateful view: state that lives between requests, a
 * {@link #render(Object)} that turns it into a {@link UiNode} tree, and Java
 * listeners bound to nodes while rendering.
 *
 * <pre>{@code
 * @SuiRoute("/counter")
 * public class CounterView extends SuiView<CounterView.State> {
 *
 *     public static class State { int count; }
 *
 *     @Override protected State initialState(RouteParams params) { return new State(); }
 *
 *     @Override protected UiNode render(State s) {
 *         return UiStack.of("counter")
 *             .child(UiText.of("count", "Clicked " + s.count + " times"))
 *             .child(on(UiAction.primary("inc", "+1")).click(e -> s.count++));
 *     }
 * }
 * }</pre>
 *
 * <p><b>The contract.</b> {@code render} is a pure function of the state: it
 * is called again after every event, and everything it binds with
 * {@link #on(UiNode)} is bound again. Listeners therefore never have to
 * survive between requests — only the state does, as JSON. A handler changes
 * the state (or calls {@link #toast}, {@link #navigate}); the framework
 * re-renders, diffs the new tree against the one the client has, and sends
 * the difference.
 *
 * <p><b>Ids.</b> Every node that receives events needs an {@code id}, and ids
 * should be stable across renders — derive them from your data
 * ({@code "order-" + order.id()}), never from a counter. An id that changes on
 * every render costs a {@code REPLACE} on every event.
 *
 * <p><b>State.</b> {@code S} is a plain JSON-able class the view owns —
 * public fields or getters/setters, a no-arg constructor. Collaborators
 * (services, repositories) come through the view's constructor and are never
 * part of the state: the factory the view is registered with makes one per
 * call, {@code register(() -> new OrdersView(orders))}.
 *
 * <p><b>Dialogs.</b> An open dialog is state, not an event: decide in
 * {@code render} whether to call {@link #dialog(UiDialog)}, and the diff opens
 * or closes it on the client. The user closing it — ×, backdrop, Escape —
 * is an event like any other: {@code on(dialog).close(e -> s.editing = null)}.
 *
 * <p><b>Components.</b> A part of the page with state and listeners of its
 * own, used in several views or several times on one, is a
 * {@link SuiComponent}, placed with {@link #child}.
 */
public abstract class SuiView<S> extends SuiStatefulPart<S> {

    // ── set by the engine ──────────────────────────────────────────────────
    private ViewContext context;
    // ── per render ─────────────────────────────────────────────────────────
    private Map<String, UiEventHandler> handlers;
    private List<UiDialog> dialogs;
    private Set<String> topics;
    private String title;
    // ── per event ──────────────────────────────────────────────────────────
    private final List<UiToast> toasts = new ArrayList<>();
    private String navigateTo;

    protected SuiView() {
        becomePage(this);
    }

    /**
     * The state a fresh instance starts with. {@code params} are the query
     * parameters of the {@code GET} that opened the view.
     */
    protected abstract S initialState(RouteParams params);

    /** The browser title for this render; {@code null} keeps the default. */
    protected final void title(String title) {
        requireRendering();
        this.title = title;
    }

    /** The route declared on a view class. */
    public static String routeOf(Class<?> view) {
        SuiRoute route = view.getAnnotation(SuiRoute.class);
        if (route == null) {
            throw new IllegalArgumentException(view.getName() + " has no @SuiRoute");
        }
        return route.value();
    }

    // ── framework side ─────────────────────────────────────────────────────
    // Public so the engine can drive the view from another package; not part
    // of the API a view author uses.

    /** Called by the engine before a render. */
    public final void attach(ViewContext context) {
        this.context = context;
    }

    /** Runs {@link #render} and collects what it, and every component in it, bound and declared. */
    public final Rendered doRender(S state) {
        handlers = new LinkedHashMap<>();
        dialogs = new ArrayList<>();
        topics = new TreeSet<>();
        title = null;
        try {
            UiNode node = renderPart(state);
            return new Rendered(node, List.copyOf(dialogs), Map.copyOf(handlers), title,
                    Collections.unmodifiableSet(topics));
        } finally {
            handlers = null;
            dialogs = null;
            topics = null;
        }
    }

    /** Toasts and navigation a handler asked for, cleared on read. */
    public final Intents drainIntents() {
        var out = new Intents(List.copyOf(toasts), navigateTo);
        toasts.clear();
        navigateTo = null;
        return out;
    }

    /** What one render produced; {@code topics} in their natural order. */
    public record Rendered(UiNode node, List<UiDialog> dialogs,
                           Map<String, UiEventHandler> handlers, String title, Set<String> topics) {
        public UiEventHandler handler(String nodeId, String event) {
            return handlers.get(key(nodeId, event));
        }
    }

    /** What a handler asked the response to do besides carrying the diff. */
    public record Intents(List<UiToast> toasts, String navigateTo) {
    }

    static String key(String nodeId, String event) {
        return nodeId + "/" + event;
    }

    // ── the page's tables, filled by this view and its components ──────────

    ViewContext attachedContext() {
        if (context == null) throw new IllegalStateException("view is not attached to an instance yet");
        return context;
    }

    void addHandler(String nodeId, String event, UiEventHandler handler) {
        String key = key(nodeId, event);
        if (handlers.containsKey(key)) {
            throw new IllegalStateException("two handlers bound for " + key
                    + " — node ids must be unique within a view");
        }
        handlers.put(key, handler);
    }

    void declareDialog(UiDialog dialog) {
        dialogs.add(dialog);
    }

    void declareTopic(String topic) {
        topics.add(topic);
    }

    void addToast(UiToast toast) {
        toasts.add(toast);
    }

    void navigateTo(String url) {
        this.navigateTo = url;
    }
}
