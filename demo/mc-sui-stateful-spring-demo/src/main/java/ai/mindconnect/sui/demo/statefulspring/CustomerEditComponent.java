package ai.mindconnect.sui.demo.statefulspring;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.FormState;
import ai.mindconnect.ui.stateful.SuiComponent;
import ai.mindconnect.ui.stateful.validation.BeanValidation;

/**
 * The form in the edit dialog: the {@link Customer} bean lives in the
 * component's state, the form is bound to it two-way and checked by its
 * annotations through Spring's validator, and "Save" hands a valid bean to
 * the {@link CustomerService}.
 */
public class CustomerEditComponent extends SuiComponent<CustomerEditComponent.State> {

    static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::getName, Customer::setName);
    static final FormField<Customer, String> EMAIL = FormField.text("email", "Email", Customer::getEmail, Customer::setEmail);

    public static class State {
        public Customer customer;
        public FormState form = new FormState();

        static State editing(Customer customer) {
            State s = new State();
            s.customer = customer;
            return s;
        }
    }

    private final CustomerService customers;
    private final FormBinding<Customer> customerForm;
    private Runnable finished = () -> { };

    public CustomerEditComponent(CustomerService customers, BeanValidation beanValidation) {
        this.customers = customers;
        this.customerForm = beanValidation.bind(Customer.class, FormBinding.of(NAME, EMAIL));
    }

    /** Called once the customer was saved or the editing cancelled. */
    public CustomerEditComponent onFinished(Runnable listener) {
        this.finished = listener;
        return this;
    }

    @Override
    protected UiNode render(State s) {
        return form("form", customerForm, s.form, s.customer)
                .action(on(UiAction.primary(id("save"), "Save")).click(e -> {
                    if (customerForm.writeBeanIfValid(e, s.form, s.customer)) {
                        customers.save(s.customer);
                        toast(UiToast.success("Customer saved."));
                        finished.run();
                    }
                }))
                .action(on(UiAction.secondary(id("cancel"), "Cancel")).click(e -> finished.run()));
    }
}
