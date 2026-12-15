package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiToast;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A page with a model: a plain object that holds everything the page shows
 * and lives between requests, a {@link #render} that turns it into a
 * {@link UiNode} tree, and Java listeners bound while rendering that change
 * the model — the framework renders again and sends the browser what changed.
 *
 * <pre>{@code
 * @SuiRoute("/counter")
 * public class CounterPage extends SuiView<CounterPage.Model> {
 *
 *     public static class Model { int count; }
 *
 *     @Override protected Model initialModel(RouteParams params) { return new Model(); }
 *
 *     @Override protected UiNode render(Model model) {
 *         return UiStack.of(
 *             UiText.of("Clicked " + model.count + " times"),
 *             on(UiAction.primary("+1")).click(e -> model.count++));
 *     }
 * }
 * }</pre>
 *
 * <p><b>The model</b> is a plain JSON-able class — fields, a no-arg
 * constructor — and holds the application's own objects: the customer being
 * edited, the page of products shown. It is stored as the instance's view
 * state, so {@code render} needs no data access: {@link #initialModel} loads
 * what the page shows first, and the listeners that change it load what it
 * shows next. A {@code transient} field is not stored; fill it in
 * {@link #beforeRender}. Collaborators (services, repositories) come through
 * the constructor: the factory the view is registered with makes one per
 * call.
 *
 * <p><b>Components</b> are fields of the view, created with it:
 * {@code private final Counter counter = new Counter();}, mounted in
 * {@code render} with a part of the model, {@code counter.of(model.apples)}.
 * What they tell the view arrives through {@link #on(Event, java.util.function.BiConsumer)}.
 *
 * <p><b>Topics</b> are what the rest of the application tells open pages:
 * {@code on(CUSTOMERS, model -> model.customers = customers.findAll())} in
 * the constructor, {@code views.publish(CUSTOMERS)} anywhere. The listeners of
 * a page's topics also run when the page is shown again (a reload, the back
 * button), since it may have missed a publish; data no topic covers is as old
 * as the last listener that loaded it.
 *
 * <p><b>Ids</b> are made for listeners that have none; a node the diff
 * should match across renders without a listener needs no id either —
 * the framework names it after its place. Ids must be unique on a page.
 */
public abstract class SuiView<M> extends SuiStatefulPart<M> {

    // ── set by the engine ──────────────────────────────────────────────────
    private ViewContext context;
    private PageForms forms = new PageForms();
    // ── per render ─────────────────────────────────────────────────────────
    private Map<String, UiEventHandler> handlers;
    private List<UiDialog> dialogs;
    private Map<String, List<UiEventHandler>> topicHandlers;
    private String title;
    private Deque<Mount> mounts;
    private Set<String> mountPrefixes;
    private Map<UiNode, UiNode> replacements;
    /** Every dialog made in this render, open or not: none stays in the tree. */
    private Set<UiNode> madeDialogs;
    // ── per event ──────────────────────────────────────────────────────────
    private final List<UiToast> toasts = new ArrayList<>();
    private String navigateTo;

    protected SuiView() {
        becomePage(this);
    }

    /**
     * The model a fresh instance starts with, with the data it shows loaded.
     * {@code params} are the query parameters of the {@code GET} that opened
     * the view.
     */
    protected abstract M initialModel(RouteParams params);

    /** The browser title for this render; {@code null} keeps the default. */
    protected final void title(String title) {
        currentMount();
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

    /** The model a fresh instance starts with. */
    public final M newModel(RouteParams params) {
        return initialModel(params);
    }

    /** The forms' kept input, as loaded with the model and stored with it. */
    final PageForms forms() {
        return forms;
    }

    final void useForms(PageForms forms) {
        this.forms = forms;
    }

    /** Runs {@link #render} and collects what it, and every component in it, bound and declared. */
    public final Rendered doRender(M model) {
        if (RENDERING.get() != null) throw new IllegalStateException("a view renders while another one does");
        handlers = new LinkedHashMap<>();
        dialogs = new ArrayList<>();
        topicHandlers = new TreeMap<>();
        title = null;
        mounts = new ArrayDeque<>();
        mountPrefixes = new HashSet<>();
        replacements = new IdentityHashMap<>();
        madeDialogs = Collections.newSetFromMap(new IdentityHashMap<>());
        RENDERING.set(this);
        forms.startRender();
        try {
            UiNode node = renderAt(new Mount(this, model, "", null));
            node = settle(node);
            forms.endRender();
            return new Rendered(node, List.copyOf(dialogs), Map.copyOf(handlers), title,
                    Collections.unmodifiableMap(topicHandlers));
        } finally {
            RENDERING.remove();
            handlers = null;
            dialogs = null;
            topicHandlers = null;
            mounts = null;
            mountPrefixes = null;
            replacements = null;
            madeDialogs = null;
        }
    }

    /**
     * After the render: dialogs leave the tree for the page's dialog layer,
     * nodes asked to be replaced are, and a dialog nobody listens to the
     * close of gets a listener that keeps it open.
     */
    private UiNode settle(UiNode root) {
        Set<UiNode> declared = madeDialogs;
        UiNode replaced = replacements.remove(root);
        if (replaced != null) root = replaced;
        if (root != null && declared.contains(root)) root = null;
        if (root != null) settleChildren(root, declared);
        for (UiDialog dialog : dialogs) {
            settleChildren(dialog, declared);
            if (dialog.getOnClose() == null) {
                addHandler(dialog.getId(), "close", e -> { });
                dialog.setOnClose(context.eventTrigger(dialog.getId(), "close", false, null));
            }
        }
        return root;
    }

    private void settleChildren(UiNode node, Set<UiNode> declared) {
        NodeTree.replaceChildren(node, child -> {
            UiNode replacement = replacements.remove(child);
            if (replacement != null) return replacement;
            return declared.contains(child) ? null : child;
        });
        for (UiNode child : NodeTree.children(node)) settleChildren(child, declared);
    }

    /** Toasts and navigation a handler asked for, cleared on read. */
    public final Intents drainIntents() {
        var out = new Intents(List.copyOf(toasts), navigateTo);
        toasts.clear();
        navigateTo = null;
        return out;
    }

    /** What one render produced; the topics listened to in their natural order. */
    public record Rendered(UiNode node, List<UiDialog> dialogs, Map<String, UiEventHandler> handlers,
                           String title, Map<String, List<UiEventHandler>> topicHandlers) {
        public UiEventHandler handler(String nodeId, String event) {
            return handlers.get(key(nodeId, event));
        }

        public Set<String> topics() {
            return topicHandlers.keySet();
        }

        /** Every listener of {@code topic} this render mounted, in mount order; {@code null} when none. */
        public UiEventHandler topicHandler(String topic) {
            List<UiEventHandler> listeners = topicHandlers.get(topic);
            if (listeners == null) return null;
            return e -> {
                for (UiEventHandler listener : listeners) listener.handle(e);
            };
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

    Mount topMount() {
        return mounts == null ? null : mounts.peek();
    }

    void enter(Mount mount) {
        if (!mountPrefixes.add(mount.prefix)) {
            throw new IllegalStateException(mount.describe() + " is mounted twice at \"" + mount.prefix
                    + "\" — mount each part of the model once, or name the mounts: of(\"name\", part)");
        }
        mounts.push(mount);
    }

    void leave(Mount mount) {
        mounts.pop();
    }

    /** After the render, {@code node} is replaced by {@code replacement} wherever it is in the tree. */
    void replaceAfterRender(UiNode node, UiNode replacement) {
        replacements.put(node, replacement);
    }

    void addHandler(String nodeId, String event, UiEventHandler handler) {
        String key = key(nodeId, event);
        if (handlers.containsKey(key)) {
            throw new IllegalStateException("two handlers bound for " + key
                    + " — node ids must be unique within a view");
        }
        handlers.put(key, handler);
    }

    void declareDialog(UiDialog dialog, boolean open) {
        madeDialogs.add(dialog);
        if (open) dialogs.add(dialog);
    }

    void addTopicHandler(String topic, UiEventHandler handler) {
        topicHandlers.computeIfAbsent(topic, t -> new ArrayList<>()).add(handler);
    }

    void addToast(UiToast toast) {
        toasts.add(toast);
    }

    void navigateTo(String url) {
        this.navigateTo = url;
    }
}
