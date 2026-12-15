package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A bound form as a page shows it, for tests outside the package: its rendered fields, its events, what it keeps. */
public final class FormBindingAccess {

    private FormBindingAccess() {
    }

    /** The fields of {@code binding} showing an empty object. */
    public static <T> List<UiField> fields(FormBinding<T> binding) {
        List<UiField> fields = new ArrayList<>();
        binding.render(null, null, id -> id, (field, ui) -> fields.add(ui));
        return fields;
    }

    /** A page that showed {@code binding}'s form, as the engine has it between a render and a listener. */
    public static Shown shown(FormBinding<?> binding) {
        return new Shown(binding);
    }

    public static final class Shown {
        private final PageForms forms = new PageForms();

        private Shown(FormBinding<?> binding) {
            forms.startRender();
            forms.rendered("", "form", binding);
            forms.endRender();
        }

        /** A click whose payload is {@code payload}, as a listener of the page gets it. */
        public UiEvent event(Map<String, Object> payload) {
            return new UiEvent("save", "click", null, payload, List.of(), null).withForms(forms);
        }

        /** Whether the form keeps input of its own — after a submit with a message — rather than showing its object. */
        public boolean keepsInput() {
            return forms.kept("form") != null;
        }

        public String fieldError(String name) {
            FormState kept = forms.kept("form");
            return kept == null ? null : kept.fieldError(name);
        }

        public String formError() {
            FormState kept = forms.kept("form");
            return kept == null ? null : kept.formError();
        }

        public Object input(String name) {
            FormState kept = forms.kept("form");
            return kept == null ? null : kept.input(name);
        }
    }
}
