package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiField;

import java.util.List;

/** The rendered fields of a binding, for tests outside the package. */
public final class FormBindingAccess {

    private FormBindingAccess() {
    }

    public static List<UiField> fields(FormBinding<?> binding, FormState state) {
        return binding.fields(state, id -> id);
    }
}
