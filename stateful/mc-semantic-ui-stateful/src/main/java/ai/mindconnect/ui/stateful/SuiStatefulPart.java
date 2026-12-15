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
import java.lang.reflect.Type;
import java.util.function.Consumer;
import java.util.function.Function;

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
    /** The page-wide id of the control whose listener runs. */
    static final ThreadLocal<String> HANDLED_NODE = new ThreadLocal<>();

    /** The page this part renders into; a view is its own. */
    private SuiView<?> page;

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
     * Listens to what a component this part creates tells it — in render,
     * next to where the component is created:
     * {@code on(editor.saved, customer -> closeDialog(editor))}.
     */
    protected final <T> void on(Event<T> event, Consumer<T> listener) {
        event.listen(currentMount(), listener);
    }

    /**
     * Listens to {@code topic}, in render:
     * {@code on(CUSTOMERS, () -> model.customers = customers.findAll())}.
     * While the page is open, a {@code views.publish(CUSTOMERS)} anywhere runs
     * {@code listener}, then the page shows the difference. The page listens
     * to the topics its last render listened to — its own and those of the
     * components it mounted. Needs the browser client.
     */
    protected final void on(Topic topic, Runnable listener) {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(listener, "listener");
        Mount mount = currentMount();
        page.addTopicHandler(topic.name(), e -> runAs(mount, listener));
    }

    /**
     * Listens to {@code topic} with nothing to do: a {@code views.publish(topic)}
     * renders the page again and shows the difference. For data read fresh
     * in {@link #beforeRender} — {@code transient} fields —, which the render
     * after the publish reads anew anyway.
     */
    protected final void on(Topic topic) {
        on(topic, () -> { });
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
     * Declares a dialog showing {@code component} under {@code title}; it
     * shows nothing until a listener opens it, {@code openDialog(component, model)},
     * with the model the component works on. The framework keeps whether it
     * is open and that model; the ×, the backdrop and Escape close it, and so
     * does {@code closeDialog(component)}. Place it anywhere in the tree.
     *
     * <p>It is named after the component's class, never after its title:
     * {@code ProductEditComponent} is {@code product-edit}, its ids
     * {@code product-edit-dialog} and {@code product-edit.save-action}.
     * Two dialogs showing one component class need a name each:
     * {@link #dialog(String, String, SuiComponent)}.
     */
    protected final <T> UiDialog dialog(String title, SuiComponent<T> component) {
        Objects.requireNonNull(title, "title");
        return dialog(nameOf(component), title, component);
    }

    /**
     * {@link #dialog(String, SuiComponent)} with a title made from the model
     * the dialog was opened with, every render:
     * {@code dialog(product -> product.id() == null ? "New product" : "Edit product", editor)}.
     */
    protected final <T> UiDialog dialog(Function<? super T, String> title, SuiComponent<T> component) {
        return dialog(nameOf(component), title, component);
    }

    /** {@link #dialog(String, SuiComponent)} under a name of the caller's choosing — for two dialogs showing one component class. */
    protected final <T> UiDialog dialog(String name, String title, SuiComponent<T> component) {
        Objects.requireNonNull(title, "title");
        return dialog(name, model -> title, component);
    }

    /** {@link #dialog(Function, SuiComponent)} under a name of the caller's choosing. */
    @SuppressWarnings("unchecked")
    protected final <T> UiDialog dialog(String name, Function<? super T, String> title, SuiComponent<T> component) {
        Objects.requireNonNull(title, "title");
        Mount mount = currentMount();
        String pageWide = mount.id(requireName(name));
        Type modelType = StateTypes.resolve(component.getClass(), SuiComponent.class);
        Object model = page.dialogs().declare(pageWide, modelType, component);
        UiNode content = model == null ? null : component.mountInDialog(mount, pageWide, model);
        UiDialog dialog = UiDialog.withId(pageWide + "-dialog", model == null ? null : title.apply((T) model), content);
        page.dialogs().alias(dialog, pageWide);
        declare(mount, dialog, pageWide, model != null);
        return dialog;
    }

    /** {@code ProductEditComponent} → {@code product-edit}: a component dialog's name. */
    private static String nameOf(SuiComponent<?> component) {
        String simple = component.getClass().getSimpleName();
        if (simple.isEmpty()) {
            throw new IllegalArgumentException("a dialog is named after its component's class, and this one has no name "
                    + "— give the dialog one: dialog(\"name\", title, component)");
        }
        String base = simple.endsWith("Component") && simple.length() > "Component".length()
                ? simple.substring(0, simple.length() - "Component".length()) : simple;
        return Mount.slug(base.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("([A-Z])([A-Z][a-z])", "$1 $2"));
    }

    /**
     * Declares a dialog showing {@code content} — a confirmation, say; it
     * shows nothing until a listener opens it, {@code openDialog(dialog)}.
     * Having no component, it is named after its title ({@code "Notice"} →
     * {@code notice-dialog}). A value the content needs comes from a
     * component: then use {@link #dialog(String, SuiComponent)}.
     */
    protected final UiDialog dialog(String title, UiNode content) {
        Mount mount = currentMount();
        String pageWide = mount.id(requireName(Mount.slug(title)));
        UiDialog dialog = UiDialog.withId(pageWide + "-dialog", title, content);
        boolean open = page.dialogs().declare(pageWide, null, dialog) != null;
        page.dialogs().alias(dialog, pageWide);
        declare(mount, dialog, pageWide, open);
        return dialog;
    }

    private void declare(Mount mount, UiDialog dialog, String name, boolean open) {
        mount.namespaced(dialog);
        page.declareDialog(dialog, name, open);
        if (open) mount.dialog(dialog);
    }

    private static String requireName(String name) {
        if (name == null || !ModelPaths.SEGMENT.matcher(name).matches()) {
            throw new IllegalArgumentException("a dialog needs a name of letters, digits, '-' and '_' — give one: "
                    + "dialog(\"name\", title, ...), got \"" + name + "\"");
        }
        return name;
    }

    // ── dialogs, from listeners ────────────────────────────────────────────

    /** Opens the dialog the last render declared for {@code component}, showing {@code model}. */
    protected final <T> void openDialog(SuiComponent<T> component, T model) {
        Objects.requireNonNull(model, "a dialog showing a component is opened with the model it shows");
        SuiView<?> page = requirePage();
        page.forms().dropUnder(page.dialogs().open(component, model));
    }

    /** Opens a dialog without a component that the last render declared. */
    protected final void openDialog(UiDialog dialog) {
        SuiView<?> page = requirePage();
        page.forms().dropUnder(page.dialogs().open(dialog, null));
    }

    /** Closes the dialog showing {@code component}; nothing happens when it is closed already. */
    protected final void closeDialog(SuiComponent<?> component) {
        requirePage().dialogs().close(component);
    }

    /** Closes {@code dialog}; nothing happens when it is closed already. */
    protected final void closeDialog(UiDialog dialog) {
        requirePage().dialogs().close(dialog);
    }

    /** Closes the dialog the control whose listener runs sits in — a Cancel button in it, say. */
    protected final void closeDialog() {
        String nodeId = HANDLED_NODE.get();
        String name = nodeId == null ? null : requirePage().dialogs().nameContaining(nodeId);
        if (name == null) throw new IllegalStateException("closeDialog() closes the dialog the clicked control sits in — "
                + "this one is in none; name the dialog: closeDialog(component) or closeDialog(dialog)");
        requirePage().dialogs().closeByName(name);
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
        String nodeId = node.getId();
        page.addHandler(nodeId, event, e -> {
            Mount before = HANDLING.get();
            String nodeBefore = HANDLED_NODE.get();
            HANDLING.set(mount);
            HANDLED_NODE.set(nodeId);
            try {
                handler.handle(e.within(mount.prefix));
            } finally {
                HANDLING.set(before);
                HANDLED_NODE.set(nodeBefore);
            }
        });
    }

    /** Runs {@code body} as {@code mount}: what it opens, toasts or fires is this mount's doing. */
    static void runAs(Mount mount, Runnable body) {
        Mount before = HANDLING.get();
        HANDLING.set(mount);
        try {
            body.run();
        } finally {
            HANDLING.set(before);
        }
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
