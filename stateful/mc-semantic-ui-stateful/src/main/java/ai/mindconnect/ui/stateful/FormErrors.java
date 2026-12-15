package ai.mindconnect.ui.stateful;

/**
 * Where messages about a form's values go when only the caller can tell
 * what is wrong — a name already taken, a row that changed meanwhile. A
 * table's {@link EditedRow} is one; a form shown with {@code form(...)} takes
 * its messages through {@link FormBinding#fieldError(UiEvent, FormField, String)}.
 */
public interface FormErrors {

    /** Puts {@code message} on {@code field}. */
    default void fieldError(FormField<?, ?> field, String message) {
        fieldError(field.name(), message);
    }

    /** Puts {@code message} on the field named {@code fieldName}. */
    void fieldError(String fieldName, String message);

    /** Puts {@code message} above the fields, for what belongs to no single field. */
    void formError(String message);
}
