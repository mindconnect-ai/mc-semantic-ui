package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiNode;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/**
 * Walks the Java {@link UiNode} tree with no per-type code: a child is any
 * field holding a node, or a list or map holding nodes — so extension types
 * are walked like the core's. {@link #replaceChildren} lets a visitor swap or
 * drop a child ({@code null} drops it from a list, clears a single field).
 */
final class NodeTree {

    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();

    private NodeTree() {
    }

    /** Hands each direct child of {@code node} to {@code replace} and keeps what it returns in its place. */
    @SuppressWarnings("unchecked")
    static void replaceChildren(UiNode node, UnaryOperator<UiNode> replace) {
        for (Field field : fieldsOf(node.getClass())) {
            Object value;
            try {
                value = field.get(node);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
            if (value instanceof UiNode child) {
                UiNode replaced = replace.apply(child);
                if (replaced != child) set(field, node, replaced);
            } else if (value instanceof List<?> list) {
                ListIterator<Object> it = ((List<Object>) list).listIterator();
                while (it.hasNext()) {
                    if (!(it.next() instanceof UiNode child)) continue;
                    UiNode replaced = replace.apply(child);
                    if (replaced == null) it.remove();
                    else if (replaced != child) it.set(replaced);
                }
            } else if (value instanceof Map<?, ?> map) {
                for (Map.Entry<Object, Object> entry : ((Map<Object, Object>) map).entrySet()) {
                    if (!(entry.getValue() instanceof UiNode child)) continue;
                    UiNode replaced = replace.apply(child);
                    if (replaced != child) entry.setValue(replaced);
                }
            }
        }
    }

    /** The direct children of {@code node}. */
    static List<UiNode> children(UiNode node) {
        List<UiNode> children = new ArrayList<>();
        replaceChildren(node, child -> {
            children.add(child);
            return child;
        });
        return children;
    }

    private static void set(Field field, Object owner, Object value) {
        try {
            field.set(owner, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Field> fieldsOf(Class<?> type) {
        return FIELDS.computeIfAbsent(type, t -> {
            List<Field> fields = new ArrayList<>();
            for (Class<?> c = t; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    Class<?> fieldType = field.getType();
                    if (UiNode.class.isAssignableFrom(fieldType) || Collection.class.isAssignableFrom(fieldType)
                            || Map.class.isAssignableFrom(fieldType) || fieldType == Object.class) {
                        field.setAccessible(true);
                        fields.add(field);
                    }
                }
            }
            return List.copyOf(fields);
        });
    }
}
