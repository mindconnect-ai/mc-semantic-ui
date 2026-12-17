package ai.mindconnect.sui.demo.statefulspring;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiColumn;
import ai.mindconnect.ui.model.UiLink;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.Topic;
import ai.mindconnect.ui.stateful.validation.BeanValidation;

import java.util.List;
import java.util.Map;

/**
 * The customer list with an edit dialog. Its collaborators are Spring beans
 * handed in by the factory the configuration registers; it listens to
 * {@link #CUSTOMERS}, so a save in another tab shows here without a click.
 */
@SuiRoute("/customers")
public class CustomerPage extends SuiView<CustomerPage.Model> {

    /** What a change to the customers is published as. */
    public static final Topic CUSTOMERS = Topic.of("customers");

    public static class Model {
        List<Customer> customers;
    }

    private final CustomerService customers;
    private final BeanValidation beanValidation;

    public CustomerPage(CustomerService customers, BeanValidation beanValidation) {
        this.customers = customers;
        this.beanValidation = beanValidation;
    }

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.customers = customers.findAll();
        return model;
    }

    @Override
    protected UiNode render(Model model) {
        title("Customers · stateful Spring demo");
        on(CUSTOMERS, () -> model.customers = customers.findAll());

        var editor = new CustomerEditComponent(beanValidation);
        on(editor.saved, customer -> {
            customers.save(customer);
            toast(UiToast.success("Customer saved."));
            closeDialog(editor);
            model.customers = customers.findAll();
        });
        on(editor.cancelled, customer -> closeDialog(editor));

        UiTable table = UiTable.of("customers", "Customers")
                .column(UiColumn.of("name", "Name"))
                .column(UiColumn.of("email", "Email"))
                .rowAction(onRow(UiAction.secondary("Edit")).click(e ->
                        customers.findById(e.rowId()).ifPresent(customer -> openDialog(editor, customer))));
        model.customers.forEach(customer -> table.row(Map.of(
                "id", customer.getId(), "name", customer.getName(), "email", customer.getEmail())));

        return UiStack.of(
                UiStack.of(UiLink.of("home", "/", "Home"), UiLink.of("chat", "/chat", "Chat"))
                        .direction(UiStack.Direction.HORIZONTAL),
                UiText.of("Edit a customer here; another tab on this page follows by push."),
                table,
                dialog("Edit customer", editor));
    }
}
