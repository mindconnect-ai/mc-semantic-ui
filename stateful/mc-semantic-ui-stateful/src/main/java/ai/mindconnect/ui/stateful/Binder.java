package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiDrawer;
import ai.mindconnect.ui.model.UiDrawerGroup;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.model.UiTrigger;
import ai.mindconnect.ui.model.UiUpload;

/**
 * Attaches server-side listeners to one node. Obtained from
 * {@link SuiStatefulPart#on(UiNode)} / {@link SuiStatefulPart#onRow(UiNode)}; every event
 * method returns the node so the call chains into the core builders.
 *
 * <p>The trigger written onto the node is a plain {@code POST} to the generic
 * event endpoint with the core's {@code APPLY_RESPONSE} behaviour. The
 * browser client, the SSR renderer and the JavaFX client all know that
 * trigger already; nothing new travels in the tree.
 */
public final class Binder<N extends UiNode> {

    private final SuiStatefulPart<?> part;
    private final N node;
    private final boolean rowScoped;
    private String payloadNodeId;

    Binder(SuiStatefulPart<?> part, N node, boolean rowScoped) {
        this.part = part;
        this.node = node;
        this.rowScoped = rowScoped;
    }

    /**
     * Which node's form values travel with the event. By default the client
     * sends the enclosing {@code UiForm}; name another node to send its
     * values instead, or to send a form's values from a button outside it.
     * The id is the node's own, as this part spells it; in a component it
     * gets the prefix like every other id.
     */
    public Binder<N> payload(String payloadNodeId) {
        this.payloadNodeId = part.pageWideId(payloadNodeId);
        return this;
    }

    /** {@link #payload} with an id that is page-wide already. */
    Binder<N> payloadOf(String pageWideNodeId) {
        this.payloadNodeId = pageWideNodeId;
        return this;
    }

    public N click(UiEventHandler handler) {
        node.setOnClick(bind("click", handler));
        return node;
    }

    public N dblClick(UiEventHandler handler) {
        node.setOnDblClick(bind("dblclick", handler));
        return node;
    }

    /** A value was committed: a select picked, a checkbox toggled, an input blurred. */
    public N change(UiEventHandler handler) {
        node.setOnChange(bind("change", handler));
        return node;
    }

    /** A value changes as the user types — one request per keystroke, so use with care. */
    public N input(UiEventHandler handler) {
        node.setOnInput(bind("input", handler));
        return node;
    }

    public N hover(UiEventHandler handler) {
        node.setOnHover(bind("hover", handler));
        return node;
    }

    public N leave(UiEventHandler handler) {
        node.setOnLeave(bind("leave", handler));
        return node;
    }

    /**
     * Files were dropped or picked. Works on a {@link UiUpload} drop zone and
     * on a {@link UiField} of type {@code FILE}; the files arrive as
     * {@link UiEvent#attachments()}.
     */
    public N upload(UiEventHandler handler) {
        part.bind(node, "upload", handler);
        UiTrigger trigger = part.context().uploadTrigger(node.getId(), "upload");
        if (node instanceof UiUpload upload) {
            upload.setOnUpload(trigger);
        } else if (node instanceof UiField field) {
            field.setOnChange(trigger);
        } else {
            throw new IllegalArgumentException("upload() needs a UiUpload or a FILE UiField, got "
                    + node.getClass().getSimpleName());
        }
        return node;
    }

    /**
     * The user picked a page of a paginated {@link UiTable}. Call
     * {@code table.paginate(...)} first; the target page arrives as
     * {@code e.intValue("page", 0)}, from the core's {@code {page}}
     * placeholder that both renderers substitute per button.
     */
    public N page(UiEventHandler handler) {
        if (!(node instanceof UiTable table) || table.getPagination() == null) {
            throw new IllegalArgumentException("page() needs a UiTable with pagination, got "
                    + node.getClass().getSimpleName());
        }
        part.bind(node, "page", handler);
        UiTrigger trigger = part.context().eventTrigger(node.getId(), "page", false, payloadNodeId);
        trigger.setUrl(trigger.getUrl() + "?page={page}");
        table.getPagination().setPageTrigger(trigger);
        return node;
    }

    /**
     * The user clicked a sortable header of a {@link UiTable} — a column
     * marked {@code asSortable()}. The column's data key arrives as
     * {@link UiEvent#sortColumn()}, the direction as
     * {@link UiEvent#sortDirection()}, from the core's {@code {column}} and
     * {@code {direction}} placeholders. The header asks for the opposite of
     * {@code table.sortedBy(...)} on the sorted column and for ascending on
     * any other, so the handler only stores what it gets and renders the
     * table sorted by it.
     */
    public N sort(UiEventHandler handler) {
        if (!(node instanceof UiTable table)) {
            throw new IllegalArgumentException("sort() needs a UiTable, got " + node.getClass().getSimpleName());
        }
        part.bind(node, "sort", handler);
        UiTrigger trigger = part.context().eventTrigger(node.getId(), "sort", false, payloadNodeId);
        trigger.setUrl(trigger.getUrl() + "?" + UiEvent.SORT_COLUMN + "={column}&" + UiEvent.SORT_DIRECTION + "={direction}");
        table.setSortTrigger(trigger);
        return node;
    }

    /**
     * The user closed a {@link UiDialog} — its ×, the backdrop, Escape; without
     * JavaScript the × posts here too —, or the X of a closable
     * {@link UiDrawer}. For a dialog the client does not remove it itself:
     * the handler changes the state, and the render that follows leaves the
     * dialog out (or keeps it, if the handler says so).
     */
    public N close(UiEventHandler handler) {
        if (node instanceof UiDialog dialog) {
            dialog.setOnClose(bind("close", handler));
        } else if (node instanceof UiDrawer drawer) {
            drawer.setOnClose(bind("close", handler));
        } else {
            throw new IllegalArgumentException("close() needs a UiDialog or a UiDrawer, got " + node.getClass().getSimpleName());
        }
        return node;
    }

    /**
     * The user opened, minimized or closed a {@link UiDrawer}; the new state
     * arrives as {@code e.value("state")} — {@code OPEN}, {@code MINIMIZED} or
     * {@code CLOSED} —, from the core's {@code {state}} placeholder.
     */
    public N stateChange(UiEventHandler handler) {
        UiDrawer drawer = drawer("stateChange()");
        UiTrigger trigger = bind("statechange", handler);
        trigger.setUrl(trigger.getUrl() + "?state={state}");
        drawer.setOnStateChange(trigger);
        return node;
    }

    /**
     * The user brought another drawer of a {@link UiDrawerGroup} to the
     * front; its id arrives as {@code e.value("drawer")}, from the core's
     * {@code {id}} placeholder.
     */
    public N activeChange(UiEventHandler handler) {
        if (!(node instanceof UiDrawerGroup group)) {
            throw new IllegalArgumentException("activeChange() needs a UiDrawerGroup, got "
                    + node.getClass().getSimpleName());
        }
        UiTrigger trigger = bind("activechange", handler);
        trigger.setUrl(trigger.getUrl() + "?drawer={id}");
        group.setOnActiveChange(trigger);
        return node;
    }

    private UiDrawer drawer(String method) {
        if (node instanceof UiDrawer drawer) return drawer;
        throw new IllegalArgumentException(method + " needs a UiDrawer, got " + node.getClass().getSimpleName());
    }

    private UiTrigger bind(String event, UiEventHandler handler) {
        part.bind(node, event, handler);
        return part.context().eventTrigger(node.getId(), event, rowScoped, payloadNodeId);
    }
}
