package ai.mindconnect.ui.stateful;

import java.util.Collections;
import java.util.Map;

/**
 * The values of a form that passed every rule, converted to their field's
 * type. Read them with the field that declared them — {@code values.get(PRICE)}
 * — to build a record or to call a bean's setters.
 */
public final class FormValues {

    private final Map<String, Object> values;

    FormValues(Map<String, Object> values) {
        this.values = Collections.unmodifiableMap(values);
    }

    /** The value of {@code field}; {@code null} for an empty field that is not required. */
    @SuppressWarnings("unchecked")
    public <V> V get(FormField<?, V> field) {
        if (!values.containsKey(field.name())) {
            throw new IllegalArgumentException("\"" + field.name() + "\" is not a field of this form");
        }
        return (V) values.get(field.name());
    }

    /** Whether these values have field {@code name} — a row's carry only its editable columns. */
    boolean contains(String name) {
        return values.containsKey(name);
    }

    Object value(String name) {
        return values.get(name);
    }

    @Override
    public String toString() {
        return "FormValues" + values;
    }
}
