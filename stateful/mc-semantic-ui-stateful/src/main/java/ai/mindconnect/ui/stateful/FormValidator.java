package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;

import java.util.Map;

/**
 * Checks a {@link FormBinding} beyond its fields' own rules: the hook for a
 * validation library, such as the Bean Validation adapter in
 * {@code mc-semantic-ui-stateful-validation}. Attach one with
 * {@link FormBinding#validateWith} or {@link TableBinding#validateWith}.
 *
 * <p>The checks of a form run in this order, and each step only for what
 * passed the one before: a field's conversion, the field's own rules
 * ({@code required()}, {@code min(...)}, {@code check(...)}),
 * {@link #validateField}, the binding's rules across fields
 * ({@link FormBinding#check}), and, once the values are written into an
 * object, {@link #validateObject}. A field that fails its own rules gets
 * only that message.
 */
public interface FormValidator<T> {

    /**
     * The message for {@code value} of {@code field} — converted, and past the
     * field's own rules —, or {@code null} when it is fine. An empty field
     * arrives as its empty value: {@code null}, {@code ""} for text kinds.
     */
    default String validateField(FormField<T, ?> field, Object value) {
        return null;
    }

    /**
     * Messages on a whole object — a bean after the form's values were
     * written into it, a record after it was built —, keyed by the name of the
     * field they belong to. A message under any other key, or under
     * {@code ""}, goes above the form. Empty when the object is fine; a bean
     * is then kept as written, otherwise its fields are set back.
     */
    default Map<String, String> validateObject(T object) {
        return Map.of();
    }

    /**
     * Adjusts a rendered field to what this validator demands — a required
     * marker, a {@code min} or {@code max} —, before the field's own
     * {@link FormField#customize}.
     */
    default void customize(FormField<T, ?> field, UiField rendered) {
    }
}
