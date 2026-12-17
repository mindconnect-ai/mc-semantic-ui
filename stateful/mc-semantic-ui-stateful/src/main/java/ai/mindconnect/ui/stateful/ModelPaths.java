package ai.mindconnect.ui.stateful;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.temporal.Temporal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Where an object sits in a model: the path of fields, list indexes and map
 * keys that leads to it from the model's root, by identity —
 * {@code "apples"}, {@code "cards.k7"}, {@code "lines.2"}. Built once per
 * model and render, breadth first, so the shortest path wins — the product
 * in {@code editing} is {@code "editing"} even while it is also a row of a
 * loaded page —; an object reachable by two equally short paths is ambiguous.
 *
 * <p>Values — strings, numbers, booleans, enums, dates, UUIDs — are never
 * found: equal values are often the same object at unrelated places.
 */
final class ModelPaths {

    /** What a path segment may be made of; the same rule as a field name. */
    static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_-]+");
    private static final int MAX_DEPTH = 8;
    private static final String AMBIGUOUS = "\0";
    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();

    private final Map<Object, String> paths = new IdentityHashMap<>();

    private ModelPaths(Object root) {
        record Visit(Object value, String path, int depth) { }
        Deque<Visit> queue = new ArrayDeque<>();
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        seen.put(root, true);
        queue.add(new Visit(root, "", 0));
        while (!queue.isEmpty()) {
            Visit visit = queue.poll();
            if (visit.depth() >= MAX_DEPTH) continue;
            for (Map.Entry<String, Object> child : childrenOf(visit.value()).entrySet()) {
                Object value = child.getValue();
                if (value == null || isValue(value)) continue;
                String path = visit.path().isEmpty() ? child.getKey() : visit.path() + SuiStatefulPart.ID_SEPARATOR + child.getKey();
                String known = paths.get(value);
                if (known == null) {
                    paths.put(value, path);
                } else if (!known.startsWith(AMBIGUOUS) && !known.equals(path) && depth(known) == depth(path)) {
                    paths.put(value, AMBIGUOUS + known + " and " + path);
                }
                if (seen.put(value, true) == null) queue.add(new Visit(value, path, visit.depth() + 1));
            }
        }
    }

    private static int depth(String path) {
        return path.split("\\.").length;
    }

    static ModelPaths of(Object root) {
        return new ModelPaths(root);
    }

    /** Whether {@code value} is a value rather than an object with a place of its own. */
    static boolean isValue(Object value) {
        return value instanceof CharSequence || value instanceof Number || value instanceof Boolean
                || value instanceof Character || value instanceof Enum<?> || value instanceof Temporal
                || value instanceof UUID || value.getClass().isPrimitive();
    }

    /** The path of {@code part}; empty when it is the root. */
    String pathOf(Object part, Object root, String what, String owner, String explicitForm) {
        if (isValue(part)) {
            throw new IllegalArgumentException(what + " got the value " + describe(part) + ", which has no place of its own in "
                    + owner + "'s model — name it: " + explicitForm);
        }
        if (part == root) return "";
        String path = paths.get(part);
        if (path == null) {
            throw new IllegalArgumentException(what + " got an object that is not in " + owner + "'s model ("
                    + part.getClass().getSimpleName() + "): keep it in a field of the model, or name it: " + explicitForm);
        }
        if (path.startsWith(AMBIGUOUS)) {
            throw new IllegalArgumentException(what + " got an object that sits at two places in " + owner + "'s model, "
                    + path.substring(1) + " — name it: " + explicitForm);
        }
        for (String segment : path.split("\\.")) {
            if (!SEGMENT.matcher(segment).matches()) {
                throw new IllegalArgumentException(what + " sits at \"" + path + "\" in " + owner
                        + "'s model, which is no id (letters, digits, '-' and '_' per step) — name it: " + explicitForm);
            }
        }
        return path;
    }

    private static String describe(Object value) {
        String text = String.valueOf(value);
        return "\"" + (text.length() > 20 ? text.substring(0, 20) + "…" : text) + "\"";
    }

    private static Map<String, Object> childrenOf(Object value) {
        Map<String, Object> children = new java.util.LinkedHashMap<>();
        if (value instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) children.put(Integer.toString(i), list.get(i));
        } else if (value instanceof Map<?, ?> map) {
            map.forEach((key, child) -> children.put(String.valueOf(key), child));
        } else if (value.getClass().isArray()) {
            if (!value.getClass().getComponentType().isPrimitive()) {
                for (int i = 0; i < Array.getLength(value); i++) children.put(Integer.toString(i), Array.get(value, i));
            }
        } else if (!(value instanceof java.util.Collection<?>)) {
            for (Field field : fieldsOf(value.getClass())) {
                try {
                    children.put(field.getName(), field.get(value));
                } catch (IllegalAccessException e) {
                    // not ours to look into
                }
            }
        }
        return children;
    }

    private static List<Field> fieldsOf(Class<?> type) {
        return FIELDS.computeIfAbsent(type, t -> {
            List<Field> fields = new ArrayList<>();
            for (Class<?> c = t; c != null && c != Object.class; c = c.getSuperclass()) {
                if (c.getName().startsWith("java.")) break;
                for (Field field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
                    try {
                        field.setAccessible(true);
                        fields.add(field);
                    } catch (RuntimeException inaccessible) {
                        // a module that does not open the class: its fields are not part of the model
                    }
                }
            }
            return Collections.unmodifiableList(fields);
        });
    }
}
