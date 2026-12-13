package ai.mindconnect.ui.stateful;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a bound form keeps between events: the user's input as sent, per
 * field name — text, or a list of texts for a multi-select — so a value that
 * could not be read is shown again as typed, and the messages of the last
 * submit, per field and for the form as a whole.
 *
 * <p>Put one in the state of the view or component that shows the form;
 * {@link FormBinding#stateOf} fills it from an object, {@link FormBinding#submit}
 * updates it. Plain JSON: {@code {"input":{"price":"abc"},"errors":{"price":"Enter a number."}}}.
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public final class FormState {

    private Map<String, Object> input = new LinkedHashMap<>();
    private Map<String, String> errors = new LinkedHashMap<>();
    private String formError;

    /** The input of field {@code name} as last sent or read from an object; {@code null} when there is none. */
    public Object input(String name) {
        return input.get(name);
    }

    /** Sets the input of field {@code name}: what the field shows until the next submit. */
    public FormState input(String name, Object raw) {
        input.put(name, raw);
        return this;
    }

    /**
     * Shows {@code value} in {@code field}, spelled as the field spells it —
     * to pre-fill one field: {@code s.form.input(COUNTRY, "DE")}.
     */
    public <V> FormState input(FormField<?, V> field, V value) {
        return input(field.name(), field.inputFor(value));
    }

    /** The message on {@code field}; {@code null} when it is fine. */
    public String fieldError(FormField<?, ?> field) {
        return fieldError(field.name());
    }

    /**
     * Puts a message on {@code field} — {@code s.form.fieldError(EMAIL, "Already taken.")}.
     * The string variants are there for code that only has a name.
     */
    public FormState fieldError(FormField<?, ?> field, String message) {
        return fieldError(field.name(), message);
    }

    /** The message on field {@code name}; {@code null} when it is fine. */
    public String fieldError(String name) {
        return errors.get(name);
    }

    /**
     * Puts a message on field {@code name} — for what only the caller can
     * tell after a valid submit, such as a SKU that is already taken.
     */
    public FormState fieldError(String name, String message) {
        errors.put(name, message);
        return this;
    }

    /** The message above the fields; {@code null} when there is none. */
    public String formError() {
        return formError;
    }

    /** Puts a message above the fields, for what belongs to no single field. */
    public FormState formError(String message) {
        this.formError = message;
        return this;
    }

    public boolean hasErrors() {
        return formError != null || !errors.isEmpty();
    }

    void clearFieldError(String name) {
        errors.remove(name);
    }

    void clearErrors() {
        errors.clear();
        formError = null;
    }
}
