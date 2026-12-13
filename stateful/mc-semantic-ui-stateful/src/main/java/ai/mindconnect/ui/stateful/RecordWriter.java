package ai.mindconnect.ui.stateful;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Builds a record of type {@code T} from a form's values with the record's
 * canonical constructor, matching fields to components by name. Everything
 * that can be wrong is found when the binding is declared: a field that
 * names no component, a value type the component cannot take, a field that
 * can be empty for a primitive component.
 */
final class RecordWriter<T> {

    private final Class<T> type;
    private final RecordComponent[] components;
    private final Set<String> boundNames;
    private final Constructor<T> constructor;

    RecordWriter(Class<T> type, List<FormField<T, ?>> fields) {
        if (!type.isRecord()) throw new IllegalArgumentException(type.getName() + " is not a record");
        this.type = type;
        this.components = type.getRecordComponents();
        Map<String, RecordComponent> byName = new HashMap<>();
        for (RecordComponent component : components) byName.put(component.getName(), component);
        for (FormField<T, ?> field : fields) {
            RecordComponent component = byName.get(field.name());
            if (component == null) {
                throw new IllegalArgumentException("field \"" + field.name() + "\" names no component of "
                        + type.getSimpleName() + " " + byName.keySet().stream().sorted().toList());
            }
            Class<?> componentType = component.getType();
            if (!boxed(componentType).isAssignableFrom(field.valueType())) {
                throw new IllegalArgumentException("field \"" + field.name() + "\" holds a " + field.valueType().getSimpleName()
                        + ", but " + type.getSimpleName() + "." + component.getName() + " is a " + componentType.getSimpleName());
            }
            if (componentType.isPrimitive() && field.canBeNull() && !field.isRequired()) {
                throw new IllegalArgumentException("field \"" + field.name() + "\" can be left empty, but "
                        + type.getSimpleName() + "." + component.getName() + " is a " + componentType.getSimpleName()
                        + ": mark the field required() or make the component " + boxed(componentType).getSimpleName());
            }
        }
        this.boundNames = fields.stream().map(FormField::name).collect(Collectors.toUnmodifiableSet());
        try {
            this.constructor = type.getDeclaredConstructor(
                    Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new));
            constructor.setAccessible(true);
            for (RecordComponent component : components) component.getAccessor().setAccessible(true);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalArgumentException("cannot use the canonical constructor of " + type.getName(), e);
        }
    }

    /**
     * A new record: bound components from {@code values} where they have
     * them, every other component from {@code existing} — or, without one,
     * {@code null}, {@code 0} or {@code false}.
     */
    T write(FormValues values, T existing) {
        Object[] arguments = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            RecordComponent component = components[i];
            String name = component.getName();
            if (boundNames.contains(name) && values.contains(name)) {
                arguments[i] = values.value(name);
            } else if (existing != null) {
                arguments[i] = read(component, existing);
            } else {
                arguments[i] = emptyValue(component.getType());
            }
        }
        try {
            return constructor.newInstance(arguments);
        } catch (InvocationTargetException e) {
            // The record's own checks, in a compact constructor, speak for themselves.
            if (e.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException("the constructor of " + type.getSimpleName() + " failed", e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot construct " + type.getSimpleName(), e);
        }
    }

    private static Object read(RecordComponent component, Object record) {
        try {
            return component.getAccessor().invoke(record);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot read " + component.getName() + " of " + record, e);
        }
    }

    private static Object emptyValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == long.class) return 0L;
        if (type == double.class) return 0d;
        if (type == float.class) return 0f;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        return 0;
    }

    private static Class<?> boxed(Class<?> type) {
        if (!type.isPrimitive()) return type;
        if (type == int.class) return Integer.class;
        if (type == long.class) return Long.class;
        if (type == boolean.class) return Boolean.class;
        if (type == double.class) return Double.class;
        if (type == float.class) return Float.class;
        if (type == short.class) return Short.class;
        if (type == byte.class) return Byte.class;
        return Character.class;
    }
}
