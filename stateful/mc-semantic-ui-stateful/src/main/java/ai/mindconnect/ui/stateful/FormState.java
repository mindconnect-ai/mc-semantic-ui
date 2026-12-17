package ai.mindconnect.ui.stateful;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the framework keeps of one form between events, next to the model and
 * out of the developer's sight: input that has not reached the bean yet —
 * text that could not be read, a rule that said no — per field name, the
 * messages, and {@code basis}, a fingerprint of the bean the input was typed
 * over. A bean changed by anything else than this input makes it stale.
 */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY,
        getterVisibility = JsonAutoDetect.Visibility.NONE, isGetterVisibility = JsonAutoDetect.Visibility.NONE)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
final class FormState implements FormErrors {

    private Map<String, Object> input = new LinkedHashMap<>();
    private Map<String, String> errors = new LinkedHashMap<>();
    private String formError;
    private String basis;

    Object input(String name) {
        return input.get(name);
    }

    boolean hasInput(String name) {
        return input.containsKey(name);
    }

    FormState input(String name, Object raw) {
        input.put(name, raw);
        return this;
    }

    void removeInput(String name) {
        input.remove(name);
    }

    String fieldError(String name) {
        return errors.get(name);
    }

    @Override
    public void fieldError(String name, String message) {
        errors.put(name, message);
    }

    String formError() {
        return formError;
    }

    @Override
    public void formError(String message) {
        this.formError = message;
    }

    boolean hasErrors() {
        return formError != null || !errors.isEmpty();
    }

    boolean isEmpty() {
        return input.isEmpty() && !hasErrors();
    }

    void clearFieldError(String name) {
        errors.remove(name);
    }

    void clearErrors() {
        errors.clear();
        formError = null;
    }

    String basis() {
        return basis;
    }

    void basis(String basis) {
        this.basis = basis;
    }
}
