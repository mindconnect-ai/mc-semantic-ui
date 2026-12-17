package ai.mindconnect.sui.demo.statefulspring;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.stateful.Event;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.SuiComponent;
import ai.mindconnect.ui.stateful.validation.BeanValidation;

/**
 * The form in the edit dialog: it shows the {@link Customer} the page is
 * editing, bound two-way and checked by its annotations through Spring's
 * validator, and tells the page when a valid customer is to be saved.
 */
public class CustomerEditComponent extends SuiComponent<Customer> {

    static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::getName, Customer::setName);
    static final FormField<Customer, String> EMAIL = FormField.text("email", "Email", Customer::getEmail, Customer::setEmail);

    final Event<Customer> saved = event();
    final Event<Customer> cancelled = event();

    private final FormBinding<Customer> customerForm;

    public CustomerEditComponent(BeanValidation beanValidation) {
        this.customerForm = beanValidation.bind(Customer.class, FormBinding.of(NAME, EMAIL));
    }

    @Override
    protected UiNode render(Customer customer) {
        return form(customerForm, customer)
                .action(on(UiAction.primary("Save")).click(e -> {
                    if (customerForm.writeBeanIfValid(e, customer)) saved.fire(customer);
                }))
                .action(on(UiAction.secondary("Cancel")).click(e -> cancelled.fire(customer)));
    }
}
