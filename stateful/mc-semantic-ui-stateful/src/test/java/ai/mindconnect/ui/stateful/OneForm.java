package ai.mindconnect.ui.stateful;

import java.util.List;
import java.util.Map;

/**
 * A page that showed one form with {@code binding}, as the engine has it
 * between a render and the listener: events made here find the form, and
 * {@link #kept()} is what the framework keeps of it.
 */
final class OneForm<T> {

    final PageForms forms = new PageForms();

    OneForm(FormBinding<T> binding) {
        forms.startRender();
        forms.rendered("", "form", binding);
        forms.endRender();
    }

    UiEvent event(Map<String, Object> payload) {
        return new UiEvent("save", "click", null, payload, List.of(), null).withForms(forms);
    }

    /** The input and messages kept for the form; {@code null} when it shows its object. */
    FormState kept() {
        return forms.kept("form");
    }
}
