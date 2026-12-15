package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiUploadedFile;
import ai.mindconnect.ui.model.UiTable;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One user interaction, as the server sees it: which node, which event, what
 * the enclosing form held, and — for row actions — which row.
 *
 * <p>The payload is what the core client harvests from the trigger's payload
 * node (by default the enclosing {@code UiForm}): input values keyed by field
 * id. A field left empty arrives as an empty string, a checkbox as
 * {@code true}/{@code false}, a multi-select as a list. Accessors below do
 * the common conversions; {@link #payload()} has the raw map.
 */
public final class UiEvent {

    /** Query names a sort trigger sends the column and direction under. */
    static final String SORT_COLUMN = "sortColumn";
    static final String SORT_DIRECTION = "sortDirection";

    private final String nodeId;
    private final String event;
    private final String rowId;
    private final Map<String, Object> payload;
    private final List<UiUploadedFile> attachments;
    private final String principal;
    /** Names (as sent) of the values a handler read, shared with the views {@link #within} makes. */
    private final Set<String> read;
    /** This event's name of a value → the name it was sent under. */
    private final Map<String, String> sentNames;
    /** The id prefix of the part this event is seen by; empty for the view. */
    private final String scope;
    /** The page's forms, for {@code FORM.submit(e)}; {@code null} for an event made by hand. */
    private final PageForms forms;

    public UiEvent(String nodeId, String event, String rowId,
                   Map<String, Object> payload, List<UiUploadedFile> attachments, String principal) {
        this(nodeId, event, rowId, payload, attachments, principal, new HashSet<>(), Map.of(), "", null);
    }

    private UiEvent(String nodeId, String event, String rowId, Map<String, Object> payload,
                    List<UiUploadedFile> attachments, String principal, Set<String> read, Map<String, String> sentNames,
                    String scope, PageForms forms) {
        this.nodeId = nodeId;
        this.event = event;
        this.rowId = rowId;
        this.payload = payload == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(payload));
        this.attachments = attachments == null ? List.of() : List.copyOf(attachments);
        this.principal = principal;
        this.read = read;
        this.sentNames = sentNames;
        this.scope = scope;
        this.forms = forms;
    }

    /** This event with the page's forms, so a listener's {@code FORM.submit(e)} finds its form. */
    UiEvent withForms(PageForms forms) {
        return new UiEvent(nodeId, event, rowId, payload, attachments, principal, read, sentNames, scope, forms);
    }

    String scope() {
        return scope;
    }

    PageForms forms() {
        return forms;
    }

    private Object get(String name) {
        if (payload.containsKey(name)) read.add(sentNames.getOrDefault(name, name));
        return payload.get(name);
    }

    /**
     * The sent values a handler read, by the name they were sent under. The
     * answer shows these fields as the render has them, so a form the view
     * cleared is cleared on the screen; input nobody read stays as typed.
     */
    Map<String, Object> readValues() {
        Map<String, Object> sent = new LinkedHashMap<>();
        Map<String, String> localNames = new HashMap<>();
        sentNames.forEach((local, sentName) -> localNames.put(sentName, local));
        for (String name : read) sent.put(name, payload.get(localNames.getOrDefault(name, name)));
        return sent;
    }

    /** Whether the event sent a value named {@code name}; does not count as reading it. */
    boolean has(String name) {
        return payload.containsKey(name);
    }

    /** Id of the node the listener was bound to. */
    public String nodeId() {
        return nodeId;
    }

    /**
     * {@code "click"}, {@code "change"}, {@code "input"}, {@code "dblclick"}, {@code "hover"}, {@code "leave"},
     * {@code "upload"}, {@code "page"}, {@code "sort"}, {@code "close"}, {@code "statechange"}, {@code "activechange"}.
     */
    public String event() {
        return event;
    }

    /**
     * For a table row action: the row's id, taken from the core's {@code {id}}
     * placeholder that both renderers substitute per row. {@code null} for
     * anything that is not a row action.
     */
    public String rowId() {
        return rowId;
    }

    /** The harvested form values, raw. Counts as reading all of them. */
    public Map<String, Object> payload() {
        payload.keySet().forEach(this::get);
        return payload;
    }

    /** A payload value as text; {@code null} when absent, the first entry when it is a list. */
    public String value(String name) {
        Object v = get(name);
        if (v instanceof List<?> list) v = list.isEmpty() ? null : list.get(0);
        return v == null ? null : String.valueOf(v);
    }

    /** {@link #value(String)}, or {@code fallback} when absent or blank. */
    public String value(String name, String fallback) {
        String v = value(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    /** A payload value as an int, {@code fallback} when absent or not a number. */
    public int intValue(String name, int fallback) {
        String v = value(name);
        if (v == null || v.isBlank()) return fallback;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** A payload value as a boolean: {@code true}, {@code "true"}, {@code "on"} and {@code "1"} count. */
    public boolean boolValue(String name) {
        Object v = get(name);
        if (v instanceof Boolean b) return b;
        String s = value(name);
        return s != null && (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("on") || s.equals("1"));
    }

    /** All values of a multi-valued field; a single value becomes a one-element list. */
    @SuppressWarnings("unchecked")
    public List<String> values(String name) {
        Object v = get(name);
        if (v == null) return List.of();
        if (v instanceof List<?> list) return ((List<Object>) list).stream().map(String::valueOf).toList();
        return List.of(String.valueOf(v));
    }

    /** For a {@code sort} event: the data key of the column to sort by; {@code null} otherwise. */
    public String sortColumn() {
        return value(SORT_COLUMN);
    }

    /**
     * For a {@code sort} event: the direction asked for — {@code DESC} when
     * the client said {@code desc}, {@code ASC} for anything else; {@code null}
     * when the event names no column.
     */
    public UiTable.SortDirection sortDirection() {
        if (sortColumn() == null) return null;
        return "desc".equalsIgnoreCase(value(SORT_DIRECTION, "")) ? UiTable.SortDirection.DESC : UiTable.SortDirection.ASC;
    }

    /** Files of an {@code upload} event; empty otherwise. */
    public List<UiUploadedFile> attachments() {
        return attachments;
    }

    /** Name of the authenticated user, or {@code null} when anonymous. */
    public String principal() {
        return principal;
    }

    /**
     * This event as the component mounted at {@code path} sees it — the
     * child's fields under their local names —, so a parent can read a
     * child's form: {@code AddressForm.FORM.submit(e.child("billing"))} for
     * the component mounted with {@code model.billing}. Nested children
     * chain: {@code e.child("order").child("address")}, or {@code e.child("order.address")}.
     */
    public UiEvent child(String path) {
        return within(path);
    }

    /**
     * This event as the part with the relative id prefix {@code prefix} sees
     * it: values whose name starts with the prefix under their local name.
     */
    UiEvent within(String prefix) {
        if (prefix == null || prefix.isEmpty()) return this;
        String scope = prefix + SuiStatefulPart.ID_SEPARATOR;
        String absolute = this.scope.isEmpty() ? prefix : this.scope + SuiStatefulPart.ID_SEPARATOR + prefix;
        Map<String, Object> local = new LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        payload.forEach((name, value) -> {
            if (!name.startsWith(scope)) {
                local.put(name, value);
                names.put(name, sentNames.getOrDefault(name, name));
            }
        });
        payload.forEach((name, value) -> {
            if (name.startsWith(scope)) {
                local.put(name.substring(scope.length()), value);
                names.put(name.substring(scope.length()), sentNames.getOrDefault(name, name));
            }
        });
        return new UiEvent(nodeId, event, rowId, local, attachments, principal, read, names, absolute, forms);
    }

    @Override
    public String toString() {
        return "UiEvent[" + nodeId + "/" + event + (rowId != null ? " row=" + rowId : "") + "]";
    }
}
