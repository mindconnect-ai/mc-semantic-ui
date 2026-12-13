package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiToast;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a {@link SuiView} and a {@link SuiComponent} have in common: a
 * {@link #render(Object)} of their own state, listeners bound with
 * {@link #on(UiNode)} into the one listener table of the page, dialogs,
 * toasts, navigation, and {@link #child} to place a component.
 *
 * <p>Every part has an id namespace: a view's is empty, a component's is the
 * chain of {@code child} names that led to it, joined by
 * {@link #ID_SEPARATOR}. {@link #id(String)} spells a local id in it.
 *
 * <p>Not extended directly: write a {@link SuiView} or a {@link SuiComponent}.
 */
public abstract class SuiStatefulPart<S> {

    /**
     * Joins child names and a local id. Kept by the event URL's path segment,
     * {@code getElementById}, the client's quoted attribute selectors and
     * form field names alike; never part of a child name.
     */
    public static final String ID_SEPARATOR = ".";

    private static final Pattern CHILD_NAME = Pattern.compile("[A-Za-z0-9_-]+");

    /** The page this part renders into; a view is its own. */
    private SuiView<?> page;
    /** Empty for a view, {@code "editor"} or {@code "editor.line-7"} for a component. */
    private String idPrefix = "";
    private boolean rendering;
    private Set<String> childNames;

    SuiStatefulPart() {
    }

    /** The tree for this state. Bind listeners with {@link #on(UiNode)} while building it. */
    protected abstract UiNode render(S state);

    // ── ids ────────────────────────────────────────────────────────────────

    /**
     * The page-wide id for {@code localId}: itself in a view, prefixed with
     * the component's namespace in a component ({@code "editor.save"}). Every
     * id inside a component goes through here — nodes, fields, dialogs — so
     * two instances of it on one page never clash.
     */
    protected final String id(String localId) {
        requireRendering();
        Objects.requireNonNull(localId, "localId");
        return idPrefix.isEmpty() ? localId : idPrefix + ID_SEPARATOR + localId;
    }

    // ── binding ────────────────────────────────────────────────────────────

    /**
     * Binds listeners to {@code node}. Each binder method sets the matching
     * trigger on the node, registers the handler for this render, and hands
     * the node back so the call slots into the existing builders:
     *
     * <pre>{@code
     * form.action(on(UiAction.primary("save", "Save")).click(e -> save(s, e)));
     * }</pre>
     *
     * <p>To listen for two events on one node, call {@code on(...)} twice.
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

    // ── components ─────────────────────────────────────────────────────────

    /**
     * Renders {@code component} here, with {@code state} — a field of this
     * part's own state, created by this part — and returns its tree to place
     * in this one. {@code name} is the component's namespace: unique among
     * this part's children in one render, stable across renders, and made of
     * letters, digits, {@code -} and {@code _}; derive it from data in a list
     * ({@code "line-" + line.id()}).
     *
     * <p>The component is made fresh in every render, so whatever the parent
     * hands it — collaborators, labels, callbacks like
     * {@code onSaved(() -> s.editing = false)} — is set right here.
     */
    protected final <C> UiNode child(String name, C state, SuiComponent<C> component) {
        requireRendering();
        Objects.requireNonNull(component, "component");
        if (name == null || !CHILD_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("a child name is made of letters, digits, '-' and '_', got \""
                    + name + "\"");
        }
        if (!childNames.add(name)) {
            throw new IllegalStateException("two children named \"" + name + "\" in " + describe()
                    + " — child names must be unique within their parent");
        }
        if (state == null) {
            throw new IllegalArgumentException("child \"" + name + "\" got no state: create it in "
                    + describe() + "'s state before rendering the child");
        }
        SuiStatefulPart<C> part = component;
        if (part.page != null) {
            throw new IllegalStateException("this " + component.getClass().getSimpleName()
                    + " was already rendered as \"" + part.idPrefix + "\"; make a new one per child");
        }
        part.page = page;
        part.idPrefix = id(name);
        return part.renderPart(state);
    }

    // ── forms ──────────────────────────────────────────────────────────────

    /**
     * A form with the fields of {@code binding} as {@code state} has them:
     * the user's last input, each field's message, the form's message above
     * them. Ids go through {@link #id(String)} — the form's and every
     * field's —, so the form works in a component as in a view. Add the
     * buttons to the returned form; read the submit with
     * {@link FormBinding#submit}.
     */
    protected final UiForm form(String localId, FormBinding<?> binding, FormState state) {
        return boundForm(localId, binding, state, null);
    }

    /**
     * {@link #form(String, FormBinding, FormState)} showing {@code bean} —
     * typically kept in this part's own state next to {@code state}: each
     * field shows the bean's value, except while {@code state} has messages,
     * when it shows the input as typed. Write into the bean with
     * {@link FormBinding#writeBeanIfValid}; with
     * {@link FormBinding#validateOnChange()} each valid field is written as
     * the user leaves it.
     */
    protected final <T> UiForm form(String localId, FormBinding<T> binding, FormState state, T bean) {
        return boundForm(localId, binding, state, Objects.requireNonNull(bean, "bean"));
    }

    private <T> UiForm boundForm(String localId, FormBinding<T> binding, FormState state, T bean) {
        requireRendering();
        Objects.requireNonNull(state, "a bound form needs its FormState — create it in the state before rendering");
        UiForm form = UiForm.of(id(localId), null);
        binding.render(state, bean, this::id, (field, rendered) -> {
            if (binding.validatesOnChange()) {
                // Only this field's value travels: the others keep what the user has typed and not yet sent.
                on(rendered).payload(rendered.getId()).change(e -> binding.changed(field, e, state, bean));
            }
            form.field(rendered);
        });
        return form.error(state.formError());
    }

    // ── tables ─────────────────────────────────────────────────────────────

    /**
     * A table with the columns of {@code binding} and the rows {@code source}
     * has for {@code state}'s page and sort; page and sort listeners are
     * bound and update {@code state}. Ids go through {@link #id(String)}, so
     * the table works in a component as in a view. Add actions and row
     * actions to {@link BoundTable#table()}; place {@link BoundTable#node()}.
     */
    protected final <T> BoundTable table(String localId, TableBinding<T> binding, TableState state,
                                         TableDataSource<T> source) {
        requireRendering();
        Objects.requireNonNull(state, "a bound table needs its TableState — create it in the state before rendering");
        Objects.requireNonNull(source, "source");
        return binding.render(this, localId, state, source);
    }

    // ── render-time declarations ───────────────────────────────────────────

    /**
     * Declares a dialog as open for this render. Call it from {@code render}
     * whenever the state says the dialog is open; leave it out to close it.
     * In a component, its id comes from {@link #id(String)}.
     *
     * <p>The user closing it — its ×, the backdrop, Escape — is an event:
     * bind it with {@code on(dialog).close(e -> s.editor = null)}, and the
     * next render leaves the dialog out. A dialog declared without a close
     * listener cannot be closed by the user alone: its close is answered
     * with a fresh render, which still has it open. The client never removes
     * a stateful dialog on its own, so the screen and the state cannot
     * disagree — not after a reload, not on the stored page.
     */
    protected final void dialog(UiDialog dialog) {
        requireRendering();
        Objects.requireNonNull(dialog.getId(), "a dialog needs an id");
        requireOwnId(dialog.getId());
        if (dialog.getOnClose() == null) on(dialog).close(e -> { });
        page.declareDialog(dialog);
    }

    /**
     * Declares that this render shows what {@code topic} names: while the
     * page is open in the browser, a {@code publish(topic)} anywhere in the
     * application makes it fetch a fresh render of its state. Call it from
     * {@code render} like {@link #dialog}: every render says again what it is
     * interested in, and leaving the call out ends the interest. A topic is a
     * plain string — {@code "products"}, {@code "order-" + id} — matched
     * exactly. Needs the browser client.
     */
    protected final void subscribe(String topic) {
        requireRendering();
        if (topic == null || topic.isBlank()) throw new IllegalArgumentException("a topic needs a name");
        page.declareTopic(topic);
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

    /** Makes a view the page it renders into. */
    final void becomePage(SuiView<?> view) {
        this.page = view;
    }

    /** Runs {@link #render} with this part marked as rendering. */
    final UiNode renderPart(S state) {
        rendering = true;
        childNames = new HashSet<>();
        try {
            return render(state);
        } finally {
            rendering = false;
            childNames = null;
        }
    }

    /**
     * Registers a listener in the page's table. A component's handler sees
     * the form values under their local names: {@code e.value("name")} for
     * the field {@code id("name")}.
     */
    final void bind(UiNode node, String event, UiEventHandler handler) {
        requireRendering();
        Objects.requireNonNull(handler, "handler");
        if (node.getId() == null || node.getId().isBlank()) {
            throw new IllegalStateException("a node needs an id to receive events: " + node);
        }
        requireOwnId(node.getId());
        String scope = idPrefix + ID_SEPARATOR;
        page.addHandler(node.getId(), event, idPrefix.isEmpty() ? handler : e -> handler.handle(e.within(scope)));
    }

    final void requireRendering() {
        if (!rendering) {
            throw new IllegalStateException(page == null && this instanceof SuiComponent<?>
                    ? getClass().getSimpleName() + " is not rendered yet — pass it to child(...) in a parent's render"
                    : "only allowed while " + describe() + ".render() runs");
        }
    }

    private SuiView<?> requirePage() {
        if (page == null) {
            throw new IllegalStateException(getClass().getSimpleName()
                    + " is not part of a page yet — pass it to child(...) in a parent's render");
        }
        return page;
    }

    /** In a component, an id that did not come from {@link #id(String)} would clash with a second instance. */
    private void requireOwnId(String id) {
        if (!idPrefix.isEmpty() && !id.startsWith(idPrefix + ID_SEPARATOR)) {
            throw new IllegalStateException("\"" + id + "\" is not an id of " + describe()
                    + " — spell it id(\"" + id + "\")");
        }
    }

    private String describe() {
        return getClass().getSimpleName() + (idPrefix.isEmpty() ? "" : " \"" + idPrefix + "\"");
    }
}
