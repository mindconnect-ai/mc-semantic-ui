package ai.mindconnect.sui.demo.statefulspring;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiColumn;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.validation.BeanValidation;

import java.util.Map;

/**
 * The customer list with an edit dialog. Its collaborators are Spring beans
 * handed in by the factory the configuration registers; it subscribes to
 * {@link #TOPIC}, so a save in another tab shows here without a click.
 */
@SuiRoute("/customers")
public class CustomerPage extends SuiView<CustomerPage.State> {

    /** What a change to the customers is published as. */
    static final String TOPIC = "customers";

    public static class State {
        /** The dialog's state; {@code null} while it is closed. */
        CustomerEditComponent.State editor;
    }

    private final CustomerService customers;
    private final BeanValidation beanValidation;

    public CustomerPage(CustomerService customers, BeanValidation beanValidation) {
        this.customers = customers;
        this.beanValidation = beanValidation;
    }

    @Override
    protected State initialState(RouteParams params) {
        return new State();
    }

    @Override
    protected UiNode render(State s) {
        title("Customers · stateful Spring demo");
        subscribe(TOPIC);
        if (s.editor != null) dialog(editDialog(s));

        UiTable table = UiTable.of("customers", "Customers")
                .column(UiColumn.of("name", "Name"))
                .column(UiColumn.of("email", "Email"))
                .rowAction(onRow(UiAction.secondary("edit", "Edit")).click(e -> customers.findById(e.rowId())
                        .ifPresent(customer -> s.editor = CustomerEditComponent.State.editing(customer))));
        customers.findAll().forEach(customer -> table.row(Map.of(
                "id", customer.getId(), "name", customer.getName(), "email", customer.getEmail())));

        return UiStack.of("customer-page")
                .child(UiText.of("intro", "Edit a customer here; another tab on this page follows by push."))
                .child(table);
    }

    private UiDialog editDialog(State s) {
        UiNode form = child("editor", s.editor,
                new CustomerEditComponent(customers, beanValidation).onFinished(() -> s.editor = null));
        return on(UiDialog.withId("edit-dialog", "Edit customer", form)).close(e -> s.editor = null);
    }
}
