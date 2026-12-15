package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.model.UiToast;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * What a {@link SuiView} and a {@link SuiComponent} have in common: a
 * {@link #render} of their model, listeners bound with {@link #on(UiNode)}
 * into the one listener table of the page, forms, tables, dialogs, toasts and
 * navigation.
 *
 * <p>Every part renders under an id prefix: a view's is empty, a mounted
 * component's is the path of its model in its parent's, joined by
 * {@link #ID_SEPARATOR} down the chain ({@code "apples"},
 * {@code "editing.address"}). Every id in a component's tree gets it —
 * nodes, fields, dialogs —, so the same component can be mounted twice.
 *
 * <p>Not extended directly: write a {@link SuiView} or a {@link SuiComponent}.
 */
public abstract class SuiStatefulPart<M> {

    /**
     * Joins the steps of an id prefix and a local id. Kept by the event URL's
     * path segment, {@code getElementById}, the client's quoted attribute
     * selectors and form field names alike.
     */
    public static final String ID_SEPARATOR = ".";

    /** The page rendering on this thread. */
    static final ThreadLocal<SuiView<?>> RENDERING = new ThreadLocal<>();
    /** The mount whose listener runs on this thread. */
    static final ThreadLocal<Mount> HANDLING = new ThreadLocal<>();

    /** The page this part renders into; a view is its own. */
    private SuiView<?> page;
    private final List<TopicListener<M>> topicListeners = new ArrayList<>();

    SuiStatefulPart() {
    }

    /**
     * The tree for this model. Reads the model and nothing else — no service,
     * no repository: what the page shows is in the model. Bind listeners with
     * {@link #on(UiNode)} while building it; a listener changes the model,
     * and the framework renders again.
     */
    protected abstract UiNode render(M model);

    /**
     * Runs before every {@link #render} — also the one that finds the
     * listener of an event — to fill what the model does not store:
     * {@code transient} fields, read fresh each time. Empty by default.
     */
    protected void beforeRender(M model) {
    }

    // ── binding ────────────────────────────────────────────────────────────

    /**
     * Binds listeners to {@code node}. Each binder method sets the matching
     * trigger on the node, registers the handler for this render, and hands
     * the node back so the call slots into the builders:
     *
     * <pre>{@code
     * on(UiAction.primary("+1")).click(e -> model.count++)
     * }</pre>
     *
     * <p>A node without an id gets one from its label and kind ({@code "+1"}
     * → {@code "plus-1-action"}, {@code "New product"} → {@code "new-product-action"}),
     * made unique in this part by a number ({@code "delete-action-2"}). To listen for two events on one node, call
     * {@code on(...)} twice.
     */
    protected final <N extends UiNode> Binder<N> on(N node) {
        return new Binder<>(this, node, false);
    }

    /**
     * Like {@link #on(UiNode)} for a {@code UiTable} row action: the trigger
     * keeps the core's {@code {id}} placeholder, so the handler learns which
     * row through {@link UiEvent#rowId()}.
     */
    protected final <N extends UiNode> Binder<N> onRow(N node) {
        return new Binder<>(this, node, true);
    }

    /**
     * Listens to what a component this part mounts tells it — once, where the
     * component is created, typically the constructor:
     * {@code on(editor.saved, (model, customer) -> model.editing = null)}.
     * {@code listener} gets this part's model of the mount the event came
     * from, and the value fired.
     */
    protected final <T> void on(Event<T> event, BiConsumer<M, T> listener) {
        event.listen(this, listener);
    }

    /**
     * Listens to {@code topic} — once, typically in the constructor:
     * {@code on(CUSTOMERS, model -> model.customers = customers.findAll())}.
     * While the page is open, a {@code views.publish(CUSTOMERS)} anywhere runs
     * {@code listener} with this part's model, then the page shows the
     * difference; the page is subscribed to the topics of itself and of the
     * components its last render mounted. Needs the browser client.
     */
    protected final void on(Topic topic, Consumer<M> listener) {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(listener, "listener");
        topicListeners.add(new TopicListener<>(topic.name(), listener));
    }

    // ── forms ──────────────────────────────────────────────────────────────

    /**
     * A form with the fields of {@code binding} showing {@code bean} — an
     * object of this part's model. The form's id is the bean's place in the
     * model ({@code "supplier"}), or {@code "form"} when the bean is the
     * part's whole model. Input that did not reach the bean yet — text that
     * cannot be read, a value a rule refused — is kept by the framework and
     * shown with its message until it is fixed. Add the buttons to the
     * returned form; read it in their listeners with
     * {@link FormBinding#writeBeanIfValid}, {@link FormBinding#writeRecordIfValid}
     * or {@link FormBinding#submit}.
     */
    protected final <T> UiForm form(FormBinding<T> binding, T bean) {
        Mount mount = currentMount();
        requireBean(bean);
        String path = mount.pathOf(bean, "form(...)", "form(\"id\", binding, bean)");
        return boundForm(mount, path.isEmpty() ? "form" : path, binding, bean);
    }

    /** {@link #form(FormBinding, Object)} with an id of its own, for a bean the model holds at no single place. */
    protected final <T> UiForm form(String id, FormBinding<T> binding, T bean) {
        Mount mount = currentMount();
        requireBean(bean);
        return boundForm(mount, Objects.requireNonNull(id, "id"), binding, bean);
    }

    private static void requireBean(Object bean) {
        if (bean == null) {
            throw new IllegalArgumentException("a form needs the object it shows — put one into the model before rendering the form");
        }
    }

    private <T> UiForm boundForm(Mount mount, String localId, FormBinding<T> binding, T bean) {
        String formId = mount.id(localId);
        PageForms forms = page.forms();
        forms.rendered(mount.prefix, formId, binding);
        FormState shown = forms.shown(formId, binding.basisOf(bean));
        UiForm form = UiForm.of(formId, null);
        mount.namespaced(form);
        binding.render(shown, bean, mount::id, (field, rendered) -> {
            mount.namespaced(rendered);
            if (binding.validatesOnChange()) {
                // Only this field's value travels: the others keep what the user has typed and not yet sent.
                new Binder<>(this, rendered, false).payloadOf(rendered.getId())
                        .change(e -> binding.changed(field, e, forms.pendingFor(formId), bean));
            }
            form.field(rendered);
        });
        return form.error(shown == null ? null : shown.formError());
    }

    // ── tables ─────────────────────────────────────────────────────────────

    /**
     * A table with the columns of {@code binding} and the rows of
     * {@code rows} — a page the model holds, see {@link TableBinding#load} —,
     * as {@code state}, a {@link TableState} of the model, has page and sort.
     * Its id is the state's place in the model, or {@code "table"} when the
     * state is the part's whole model. The sort and paging listeners only
     * update {@code state}: use this for rows filled in {@link #beforeRender}.
     */
    protected final <T> UiTable table(TableBinding<T> binding, TableState state, TablePage<T> rows) {
        return table(binding, state, rows, null, null);
    }

    /**
     * {@link #table(TableBinding, TableState, TablePage)} whose sort, page and
     * "load more" listeners call {@code reload} after updating {@code state}
     * — typically {@code () -> model.products = PRODUCTS.load(model.table, source)}.
     */
    protected final <T> UiTable table(TableBinding<T> binding, TableState state, TablePage<T> rows, Runnable reload) {
        return table(binding, state, rows, reload, null);
    }

    /**
     * {@link #table(TableBinding, TableState, TablePage, Runnable)} for a table
     * with editable columns: a valid Save of an edited row calls
     * {@code rowSave}, then {@code reload}; the row stays in edit mode when
     * {@code rowSave} put a message on the {@link EditedRow}.
     */
    protected final <T> UiTable table(TableBinding<T> binding, TableState state, TablePage<T> rows, Runnable reload,
                                      RowSaveHandler rowSave) {
        Mount mount = currentMount();
        Objects.requireNonNull(state, "a table needs its TableState — keep one in the model");
        if (rows == null) {
            throw new IllegalArgumentException("table(...) got no rows: fill them into the model when it is made and "
                    + "in the listeners that change them, or in beforeRender for a transient field");
        }
        String path = mount.pathOf(state, "table(...)", "keep the TableState at one place in the model");
        return binding.render(this, mount, path.isEmpty() ? "table" : path, state, rows,
                reload == null ? () -> { } : reload, rowSave);
    }

    // ── render-time declarations ───────────────────────────────────────────

    /**
     * A dialog showing {@code content} — open while there is content: a
     * component mounted with {@code null} ({@code editor.of(model.editing)})
     * renders nothing, and so the dialog is closed. Place it anywhere in the
     * tree, or leave it out of the tree; it opens over the page either way.
     *
     * <p>The user closing it — its ×, the backdrop, Escape — is an event:
     * {@code on(dialog(...)).close(e -> model.editing = null)}. Without a
     * close listener the user cannot close it alone: the next render still has
     * it. Its id is the mounted component's prefix and {@code -dialog}
     * ({@code "editing-dialog"}), or made from the title.
     */
    protected final UiDialog dialog(String title, UiNode content) {
        Mount mount = currentMount();
        String childPrefix = content == null ? null : mount.childPrefixOf(content);
        String slug = Mount.slug(title);
        UiDialog dialog = UiDialog.withId(childPrefix != null ? childPrefix + "-dialog"
                : mount.id(mount.generatedId((slug.isEmpty() ? "" : slug + "-") + "dialog")), title, content);
        mount.namespaced(dialog);
        page.declareDialog(dialog, content != null);
        if (content != null) mount.dialog(dialog);
        return dialog;
    }

    // ── intents, from handlers ─────────────────────────────────────────────

    /** Shows a toast with this response. */
    protected final void toast(UiToast toast) {
        requirePage().addToast(toast);
    }

    /** {@link #toast(UiToast)} with an info toast. */
    protected final void toast(String message) {
        toast(UiToast.info(message));
    }

    /**
     * Leaves this view for {@code url} once the handler returns. The response
     * becomes a page navigation instead of a patch; the instance stays in the
     * store until it expires, so the back button still finds it.
     */
    protected final void navigate(String url) {
        requirePage().navigateTo(url);
    }

    /** {@link #navigate(String)} to another view's route. */
    protected final void navigate(Class<? extends SuiView<?>> view) {
        navigate(SuiView.routeOf(view));
    }

    /** {@link #navigate(String)} to another view's route with query parameters. */
    protected final void navigate(Class<? extends SuiView<?>> view, Map<String, String> params) {
        var sb = new StringBuilder(SuiView.routeOf(view));
        char sep = '?';
        for (var e : params.entrySet()) {
            sb.append(sep).append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
              .append('=').append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
            sep = '&';
        }
        navigate(sb.toString());
    }

    /** Where this instance lives; available during render and in handlers. */
    protected final ViewContext context() {
        return requirePage().attachedContext();
    }

    // ── framework side ─────────────────────────────────────────────────────

    final void becomePage(SuiView<?> view) {
        this.page = view;
    }

    final SuiView<?> page() {
        return page;
    }

    /**
     * Renders this part as {@code mount}: {@link #beforeRender}, {@link #render},
     * then every id in the tree that is not page-wide yet gets the prefix.
     */
    @SuppressWarnings("unchecked")
    final UiNode renderAt(Mount mount) {
        page.enter(mount);
        try {
            M model = (M) mount.model;
            beforeRender(model);
            UiNode root = render(model);
            mount.namespaceTree(root);
            for (TopicListener<M> topicListener : topicListeners) {
                page.addTopicHandler(topicListener.topic(), e -> runAs(mount, () -> topicListener.listener().accept(model)));
            }
            return root;
        } finally {
            page.leave(mount);
        }
    }

    /** Registers a listener in the page's table; it runs as this mount, and sees the values under local names. */
    final void bind(UiNode node, String event, UiEventHandler handler) {
        Mount mount = currentMount();
        Objects.requireNonNull(handler, "handler");
        mount.ensureId(node);
        page.addHandler(node.getId(), event, e -> runAs(mount, () -> handler.handle(e.within(mount.prefix))));
    }

    private interface Body {
        void run() throws Exception;
    }

    private static void runAs(Mount mount, Body body) throws Exception {
        Mount before = HANDLING.get();
        HANDLING.set(mount);
        try {
            body.run();
        } finally {
            HANDLING.set(before);
        }
    }

    private record TopicListener<M>(String topic, Consumer<M> listener) {
    }

    /** The page-wide id of a node this part names by its local id — a payload node, say. */
    final String pageWideId(String localId) {
        return currentMount().id(localId);
    }

    /** The mount this part renders as right now; anything else is a mistake worth a clear message. */
    final Mount currentMount() {
        SuiView<?> rendering = RENDERING.get();
        Mount mount = rendering == null ? null : rendering.topMount();
        if (mount == null || mount.part != this) {
            throw new IllegalStateException("only allowed while " + getClass().getSimpleName() + ".render() runs"
                    + (this instanceof SuiComponent<?> ? " — mount it with of(...) in a parent's render" : ""));
        }
        return mount;
    }

    private SuiView<?> requirePage() {
        if (page == null) {
            throw new IllegalStateException(getClass().getSimpleName()
                    + " is not part of a page yet — mount it with of(...) in a parent's render");
        }
        return page;
    }
}
