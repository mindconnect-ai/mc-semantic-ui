package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiColumn;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiList;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiRow;
import ai.mindconnect.ui.model.UiTreeNode;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One place a part renders in one render: the view at the root, or a
 * component mounted with a part of its parent's model. Knows the id prefix
 * — the chain of model paths that led here —, the model, and which nodes of
 * its tree already carry a page-wide id. When the part's render returns,
 * every other id in its tree gets the prefix.
 */
final class Mount {

    final SuiStatefulPart<?> part;
    final Object model;
    /** Empty for the view, {@code "apples"} or {@code "cards.k7.editor"} for a component. */
    final String prefix;
    final Mount parent;
    private final Set<UiNode> namespaced = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Roots of components mounted here → their id prefix; their trees are theirs. */
    private final Map<UiNode, String> childRoots = new IdentityHashMap<>();
    private final List<UiDialog> dialogs = new ArrayList<>();
    private final Map<String, Integer> generated = new HashMap<>();
    private ModelPaths paths;

    Mount(SuiStatefulPart<?> part, Object model, String prefix, Mount parent) {
        this.part = part;
        this.model = model;
        this.prefix = prefix;
        this.parent = parent;
    }

    /** The page-wide id of {@code localId} here. */
    String id(String localId) {
        return prefix.isEmpty() ? localId : prefix + SuiStatefulPart.ID_SEPARATOR + localId;
    }

    /** Where {@code part} sits in this mount's model; empty for the model itself. */
    String pathOf(Object part, String what, String explicitForm) {
        if (paths == null) paths = ModelPaths.of(model);
        return paths.pathOf(part, model, what, describe(), explicitForm);
    }

    /** Gives {@code node} a page-wide id: its own one prefixed, or one made from its label. */
    void ensureId(UiNode node) {
        if (namespaced.contains(node)) return;
        String local = node.getId();
        if (local == null || local.isBlank()) local = generatedId(baseOf(node));
        node.setId(id(local));
        namespaced.add(node);
    }

    /** {@code node} already has its page-wide id. */
    void namespaced(UiNode node) {
        namespaced.add(node);
    }

    /** A local id from {@code base}, made unique here by a suffix: {@code save}, {@code save-2}. */
    String generatedId(String base) {
        int n = generated.merge(base, 1, Integer::sum);
        return n == 1 ? base : base + "-" + n;
    }

    void childMounted(UiNode root, String childPrefix) {
        if (root != null) childRoots.put(root, childPrefix);
    }

    /** The prefix of the component whose tree {@code node} is the root of; {@code null} for any other node. */
    String childPrefixOf(UiNode node) {
        return childRoots.get(node);
    }

    void dialog(UiDialog dialog) {
        dialogs.add(dialog);
    }

    /** Prefixes every id in {@code root}'s tree — and in the dialogs declared here — that is not page-wide yet. */
    void namespaceTree(UiNode root) {
        if (prefix.isEmpty()) return;
        if (root != null && (root.getId() == null || root.getId().isBlank()) && !namespaced.contains(root)) {
            // The component's root is named after the mount: "apples", and its own nodes "apples~0", ….
            root.setId(prefix);
            namespaced.add(root);
        }
        if (root != null) namespace(root);
        dialogs.forEach(this::namespace);
    }

    private void namespace(UiNode node) {
        if (childRoots.containsKey(node)) return;
        if (!namespaced.contains(node) && !keepsItsId(node) && node.getId() != null && !node.getId().isBlank()) {
            node.setId(id(node.getId()));
            namespaced.add(node);
        }
        for (UiNode child : NodeTree.children(node)) namespace(child);
    }

    /** Rows, list items and tree nodes carry the data's ids, which their triggers hand back; columns are named after their table. */
    private static boolean keepsItsId(UiNode node) {
        return node instanceof UiRow || node instanceof UiColumn || node instanceof UiList.Item || node instanceof UiTreeNode;
    }

    String describe() {
        return part.getClass().getSimpleName() + (prefix.isEmpty() ? "" : " at \"" + prefix + "\"");
    }

    /**
     * What a node without an id is called after: its label, else its title,
     * and its kind — {@code "save-action"} —, so
     * a made id rarely meets one written by hand; "+1" and "−1" are
     * {@code "plus-1-action"} and {@code "minus-1-action"}.
     */
    static String baseOf(UiNode node) {
        String text = text(node, "getLabel");
        if (text == null) text = node.getTitle();
        String kind = slug(node.getClass().getSimpleName().replaceFirst("^Ui", ""));
        if (kind.isEmpty()) kind = "node";
        String slug = slug(text);
        return slug.isEmpty() ? kind : slug + "-" + kind;
    }

    static String slug(String text) {
        if (text == null) return "";
        String slug = text.replace("+", " plus ").replace("−", " minus ").replaceAll("^-|(\\s)-", "$1 minus ")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return slug.length() > 40 ? slug.substring(0, 40).replaceAll("-+$", "") : slug;
    }

    private static String text(UiNode node, String getter) {
        try {
            Method method = node.getClass().getMethod(getter);
            Object value = method.invoke(node);
            return value instanceof String s && !s.isBlank() ? s : null;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }
}
