package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiLink;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.FormState;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.validation.BeanValidation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

/**
 * Two-way binding: the {@link Supplier} bean lives in the view's state, the
 * form shows it, each field is checked by the bean's annotations as the user
 * leaves it (in SPA mode) and a valid value is written straight into the
 * bean — the summary above the form follows. "Save" checks the whole form
 * once more and keeps a copy. {@link ProductEditor} is the one-way, record
 * based counterpart.
 */
@SuiRoute("/supplier")
public class SupplierView extends SuiView<SupplierView.State> {

    /** No Expression Language needed: the parameter interpolator does without. */
    static final Validator VALIDATOR = Validation.byDefaultProvider().configure()
            .messageInterpolator(new ParameterMessageInterpolator()).buildValidatorFactory().getValidator();

    static final FormField<Supplier, String> NAME = FormField.text("name", "Name", Supplier::getName, Supplier::setName);
    static final FormField<Supplier, String> EMAIL = FormField.text("email", "Email", Supplier::getEmail, Supplier::setEmail);
    static final FormField<Supplier, Integer> LEAD_DAYS = FormField.integer("leadDays", "Lead time (days)",
            Supplier::getLeadDays, Supplier::setLeadDays);
    static final FormField<Supplier, Boolean> PREFERRED = FormField.bool("preferred", "Preferred supplier",
            Supplier::isPreferred, Supplier::setPreferred);
    static final FormBinding<Supplier> SUPPLIER_FORM = BeanValidation.of(VALIDATOR)
            .bind(Supplier.class, FormBinding.of(NAME, EMAIL, LEAD_DAYS, PREFERRED).validateOnChange());

    public static class State {
        public Supplier supplier = new Supplier();
        public FormState form = new FormState();
        public String lastSaved;
    }

    @Override
    protected State initialState(RouteParams params) {
        State s = new State();
        s.supplier.setName("Acme Tools");
        s.supplier.setEmail("orders@acme.example");
        s.supplier.setLeadDays(5);
        return s;
    }

    @Override
    protected UiNode render(State s) {
        title("Supplier · stateful demo");
        Supplier supplier = s.supplier;
        return UiStack.of("supplier-page")
                .child(UiText.of("summary", supplier.getName() + " · " + supplier.getEmail() + " · delivers in "
                        + supplier.getLeadDays() + " days" + (supplier.isPreferred() ? " · preferred" : "")))
                .child(form("supplier", SUPPLIER_FORM, s.form, supplier)
                        .action(on(UiAction.primary("save", "Save")).click(e -> {
                            if (SUPPLIER_FORM.writeBeanIfValid(e, s.form, supplier)) {
                                s.lastSaved = supplier.getName();
                                toast(UiToast.success("Supplier saved."));
                            }
                        })))
                .child(UiText.of("saved", s.lastSaved == null ? "Not saved yet." : "Last saved: " + s.lastSaved))
                .child(UiText.of("hint", "In SPA mode leave a field: its annotations check it at once, and a "
                        + "valid value goes into the bean — watch the summary."))
                .child(UiLink.of("back", "/products", "← Products"));
    }
}
