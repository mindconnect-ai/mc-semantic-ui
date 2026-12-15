package ai.mindconnect.sui.demo.statefulspring;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiColumn;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.validation.BeanValidation;

import java.util.List;
import java.util.Map;

/**
 * The customer list with an edit dialog. Its collaborators are Spring beans
 * handed in by the factory the configuration registers; it subscribes to
 * {@link #TOPIC}, so a save in another tab shows here without a click.
 */
@SuiRoute("/customers")
public class CustomerPage extends SuiView<CustomerPage.Model> {

    /** What a change to the customers is published as. */
    static final String TOPIC = "customers";

    public static class Model {
        List<Customer> customers;
        /** The customer in the dialog; {@code null} while it is closed. */
        Customer editing;
    }

    private final CustomerService customers;
    private final CustomerEditComponent editor;

    public CustomerPage(CustomerService customers, BeanValidation beanValidation) {
        this.customers = customers;
        this.editor = new CustomerEditComponent(beanValidation);
        on(editor.saved, (model, customer) -> {
            customers.save(customer);
            toast(UiToast.success("Customer saved."));
            model.editing = null;
            model.customers = customers.findAll();
        });
        on(editor.cancelled, (model, customer) -> model.editing = null);
    }

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.customers = customers.findAll();
        return model;
    }

    @Override
    protected void refresh(Model model) {
        model.customers = customers.findAll();
    }

    @Override
    protected UiNode render(Model model) {
        title("Customers · stateful Spring demo");
        subscribe(TOPIC);
        UiTable table = UiTable.of("customers", "Customers")
                .column(UiColumn.of("name", "Name"))
                .column(UiColumn.of("email", "Email"))
                .rowAction(onRow(UiAction.secondary("Edit")).click(e ->
                        model.editing = customers.findById(e.rowId()).orElse(null)));
        model.customers.forEach(customer -> table.row(Map.of(
                "id", customer.getId(), "name", customer.getName(), "email", customer.getEmail())));
        return UiStack.of(
                UiText.of("Edit a customer here; another tab on this page follows by push."),
                table,
                on(dialog("Edit customer", editor.of(model.editing))).close(e -> model.editing = null));
    }
}
