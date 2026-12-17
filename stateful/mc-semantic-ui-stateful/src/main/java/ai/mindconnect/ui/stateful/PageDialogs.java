package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiNode;
import com.fasterxml.jackson.databind.JsonNode;

import java.lang.reflect.Type;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The dialogs of a page that are open, and the model each was opened with —
 * stored next to the page's model, so neither the model nor the page author
 * keeps them. A render declares the page's dialogs; a listener opens or closes
 * one by its handle (the component it shows, or the dialog). A dialog the
 * last render did not declare is closed.
 */
final class PageDialogs {

    /** An open dialog: its model as stored, read as the component's type once it is declared. */
    private static final class Entry {
        JsonNode json;
        Object model;

        static Entry of(Object model) {
            Entry entry = new Entry();
            entry.model = model;
            return entry;
        }
    }

    private final Map<String, Entry> open = new LinkedHashMap<>();
    private final BiFunction<JsonNode, Type, Object> reader;
    private Map<Object, String> handles = new IdentityHashMap<>();
    private Set<String> declared = new HashSet<>();
    private Map<String, UiDialog> nodes = new LinkedHashMap<>();

    PageDialogs() {
        this(Map.of(), null);
    }

    PageDialogs(Map<String, JsonNode> stored, BiFunction<JsonNode, Type, Object> reader) {
        this.reader = reader;
        stored.forEach((name, json) -> {
            Entry entry = new Entry();
            entry.json = json;
            open.put(name, entry);
        });
    }

    void startRender() {
        handles = new IdentityHashMap<>();
        declared = new HashSet<>();
        nodes = new LinkedHashMap<>();
    }

    /**
     * Declares dialog {@code name}, reachable through {@code handles}; answers
     * whether it is open and, for a dialog showing a component, its model.
     */
    Object declare(String name, Type modelType, Object... handles) {
        if (!declared.add(name)) {
            throw new IllegalStateException("two dialogs are named \"" + name + "\" — name one: dialog(\"name\", title, ...)");
        }
        for (Object handle : handles) this.handles.put(handle, name);
        Entry entry = open.get(name);
        if (entry == null) return null;
        if (entry.model == null && modelType != null && entry.json != null && !entry.json.isNull()) {
            entry.model = reader.apply(entry.json, modelType);
        }
        return entry.model == null ? Boolean.TRUE : entry.model;
    }

    /** {@code handle} names dialog {@code name} too — the dialog node of a dialog declared for a component. */
    void alias(UiDialog dialog, String name) {
        handles.put(dialog, name);
        nodes.put(name, dialog);
    }

    /** The name of the open dialog whose content holds node {@code id}, else {@code null}. */
    String nameContaining(String id) {
        for (var entry : nodes.entrySet()) {
            if (open.containsKey(entry.getKey()) && holds(entry.getValue(), id)) return entry.getKey();
        }
        return null;
    }

    private static boolean holds(UiNode node, String id) {
        if (id.equals(node.getId())) return true;
        for (UiNode child : NodeTree.children(node)) if (holds(child, id)) return true;
        return false;
    }

    boolean isOpen(String name) {
        return open.containsKey(name);
    }

    /** Opens the dialog {@code handle} names with {@code model}; answers its name. */
    String open(Object handle, Object model) {
        String name = nameOf(handle);
        open.put(name, Entry.of(model));
        return name;
    }

    void close(Object handle) {
        open.remove(nameOf(handle));
    }

    void closeByName(String name) {
        open.remove(name);
    }

    /** After a render: what it did not declare is closed. */
    void endRender() {
        open.keySet().retainAll(declared);
    }

    boolean isEmpty() {
        return open.isEmpty();
    }

    /** What is stored: each open dialog's name and model ({@code null} for a dialog without a component). */
    Map<String, JsonNode> stored(Function<Object, JsonNode> writer) {
        Map<String, JsonNode> out = new LinkedHashMap<>();
        open.forEach((name, entry) -> out.put(name, entry.model != null ? writer.apply(entry.model) : entry.json));
        return out;
    }

    private String nameOf(Object handle) {
        String name = handles.get(handle);
        if (name == null) {
            throw new IllegalStateException("this dialog is not declared by the page's last render — declare it in render "
                    + "with dialog(title, ...) and open it from a listener");
        }
        return name;
    }
}
