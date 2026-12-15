package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiLink;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.validation.BeanValidation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

/**
 * Two-way binding: the {@link Supplier} bean is in the model, the form shows
 * it, each field is checked by the bean's annotations as the user leaves it
 * (in SPA mode) and a valid value is written straight into the bean — the
 * summary above the form follows. "Save" checks the whole form once more.
 * {@link ProductEditComponent} is the record based counterpart.
 */
@SuiRoute("/supplier")
public class SupplierPage extends SuiView<SupplierPage.Model> {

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

    public static class Model {
        Supplier supplier = new Supplier("Acme Tools", "orders@acme.example", 5);
        String lastSaved;
    }

    @Override
    protected Model initialModel(RouteParams params) {
        return new Model();
    }

    @Override
    protected UiNode render(Model model) {
        title("Supplier · stateful demo");
        Supplier supplier = model.supplier;
        return UiStack.of(
                UiText.of(supplier.getName() + " · " + supplier.getEmail() + " · delivers in "
                        + supplier.getLeadDays() + " days" + (supplier.isPreferred() ? " · preferred" : "")),
                form(SUPPLIER_FORM, supplier).action(on(UiAction.primary("Save")).click(e -> {
                    if (SUPPLIER_FORM.writeBeanIfValid(e, supplier)) {
                        model.lastSaved = supplier.getName();
                        toast(UiToast.success("Supplier saved."));
                    }
                })),
                UiText.of(model.lastSaved == null ? "Not saved yet." : "Last saved: " + model.lastSaved),
                UiText.of("In SPA mode leave a field: its annotations check it at once, and a "
                        + "valid value goes into the bean — watch the summary."),
                UiLink.of("back", "/products", "← Products"));
    }
}
