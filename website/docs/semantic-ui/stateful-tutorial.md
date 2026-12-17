---
title: "Tutorial: a stateful admin page"
sidebar_position: 13
---

# Tutorial: a stateful admin page

:::warning Experimental

Stateful views are new and experimental. The API, the wire format and the
stored view state may change in any release, without a migration path. Try
them, and expect to adapt your code when you upgrade.

:::

This tutorial builds one small admin page for **customers** with the
stateful add-on, step by step: a list, a form with validation, a dialog, a
reusable form component, a sortable table with editing in the row, tabs,
live updates from other tabs, a form that writes into its object, and Bean
Validation. Each step adds one idea and shows the code that changes. The
finished classes are at the [end](#11-the-whole-thing).

One rule runs through all of it: **the model holds what the page shows.**
`initialModel` loads it, the listeners change it and load what it shows
next, and `render` only reads it.

It assumes you know Java and have skimmed [Stateful views](./stateful-views.md),
the reference this page links to instead of repeating it. How it works
underneath is described in [How stateful views work](./stateful-architecture.md).
If you know Swing or Vaadin, [Compared with Vaadin and Swing](./stateful-compared.md)
maps what you know onto this model.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful</artifactId>
  <version>0.6.1</version>
</dependency>
<!-- a host: the JDK's own server here, or mc-semantic-ui-endpoint-spring -->
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-endpoint-jdk</artifactId>
  <version>0.6.1</version>
</dependency>
<!-- renders the page as HTML; optional in the core, so name it -->
<dependency>
  <groupId>com.github.jknack</groupId>
  <artifactId>handlebars</artifactId>
  <version>4.3.1</version>
</dependency>
```

The stateful modules are first published with the release that follows
0.6.0; no earlier version has them.

The data is a record and a repository. The repository here keeps the
customers in memory (it is printed in full [at the end](#11-the-whole-thing));
yours queries a database.

```java
public record Customer(UUID id,
                       @NotBlank @Size(min = 2, max = 60) String name,
                       @NotBlank @Email String email,
                       @NotBlank String tier,
                       @Min(0) @Max(100000) BigDecimal creditLimit) {

    /** A customer not saved yet: no id, a standard tier. */
    public static Customer blank() {
        return new Customer(null, "", "", "standard", null);
    }

    public Customer withId(UUID id) {
        return new Customer(id, name, email, tier, creditLimit);
    }
}
```

The annotations are for [step 10](#10-bean-validation); the steps before it
do not need them.

## 1. A view and its model

A page is a `SuiView<Model>`. `Model` is a plain class holding what the page
shows and what the user chose; `initialModel` makes it when the page is
opened; `render` turns it into a tree with the usual builders.

```java
@SuiRoute("/customers")
public class CustomersPage extends SuiView<CustomersPage.Model> {

    public static class Model {
        boolean premiumOnly;
        List<Customer> customers;
    }

    private final CustomerRepository customers;

    public CustomersPage(CustomerRepository customers) {
        this.customers = customers;
    }

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.premiumOnly = "premium".equals(params.query("tier"));
        load(model);
        return model;
    }

    private void load(Model model) {
        model.customers = customers.all().stream()
                .filter(c -> !model.premiumOnly || c.tier().equals("premium"))
                .toList();
    }

    @Override
    protected UiNode render(Model model) {
        UiStack list = UiStack.of("customer-list");
        model.customers.forEach(c -> list.child(UiText.of("customer-" + c.id(), c.name() + " · " + c.email())));
        return UiStack.of(
                on(UiAction.secondary("premium-only", model.premiumOnly ? "Show all" : "Premium only")).click(e -> {
                    model.premiumOnly = !model.premiumOnly;
                    load(model);
                }),
                list);
    }
}
```

`on(node).click(listener)` binds a Java listener and hands the node back, so
it slots into the builder chain. The listener changes the model — the
choice, and the list it loads for it. The framework renders again, compares
the new tree with the one the browser has, and answers with the difference.
A click on *Premium only* comes back as one `MERGE` for the button's label
and one `REMOVE` per customer that left the list. You wrote no endpoint and
no patch.

**What goes into the model.** What the page shows and what the user chose:
the rows, a filter, the open tab, the page of a table, the object in a form.
`render` reads the model, not the repository: `initialModel` and the
listeners load the data. Collaborators come in through the
constructor and are never stored in the model. The model is kept as JSON
between two events, so use plain fields of JSON-able types; how big it may
get depends on where it is kept ([step 8](#8-where-the-state-lives)).

Mount the view on the endpoint framework. With the JDK's own server:

```java
var customers = new CustomerRepository();
var views = new SuiViewEndpoint()
        .register(() -> new CustomersPage(customers));
customers.onChange(() -> views.publish(CustomersPage.CUSTOMERS));

var document = new SuiHtmlDocument(new SuiServerRenderer());
var withSpa = new SuiHtmlDocument.Options(null, "/spa/spa-bootstrap.js", null);

var router = new UiRouter().add(views);
try (var server = UiHttpServer.on(router)
        .port(9193)
        .html(page -> document.render(page, withSpa))
        .start()) {
    System.out.println("http://localhost:" + server.port() + "/customers");
    Thread.currentThread().join();
}
```

`withSpa` names the script that turns the server-rendered page into the live
client. It is a file of your application, `src/main/resources/static/spa/spa-bootstrap.js`
— the JDK server serves `static/` from the classpath, and the client bundle
under `/sui/` from the core's jar:

```js
import { SuiRenderer, installDefaultHandlers } from "/sui/renderer.js";
import { SuiEventBus } from "/sui/eventbus.js";

const root = document.getElementById("sui-root");
const bus = new SuiEventBus(installDefaultHandlers(new SuiRenderer(root)), root);
bus.setFetcher((input, init = {}) => {
    const headers = new Headers(init.headers ?? {});
    headers.set("Accept", "application/json");          // ask for patches, not pages
    return fetch(input, { ...init, headers, credentials: "same-origin" });
});
```

Leave the options out — `.html(document::render)` — and the page is plain
HTML without JavaScript: steps 1 to 5 work the same, but editing in a row
(step 6), push and state in the client (steps 7 and 8) and checking a field
as the user leaves it (step 9) need the script.

(The `publish` line belongs to step 7; ignore it for now.) With Spring Boot
and `mc-semantic-ui-endpoint-spring`, a `UiEndpoints` bean is mounted by
itself; see [With Spring Boot](./stateful-views.md#with-spring-boot).

`GET /customers` opens an instance of the view and lands on
`/customers?_v=<instance id>`. Every listener posts to
`/sui/s/<instance id>/<node id>/<event>`.

**Ids.** A node with a listener needs an id, and ids are what the diff
matches on. A node you give none gets one made from its label and kind:
*Premium only* would be `premium-only-action`, *+1* `plus-1-action`. That
id changes with the label, so this button, whose label changes, gets its
own: `UiAction.secondary("premium-only", …)`. The list's rows carry ids
from the data (`"customer-" + c.id()`), never from a counter or a loop
index, so a removed customer is a `REMOVE` and not a shifted list. Two nodes
with the same id fail the render with an error naming it.

:::warning `render` runs twice per event
`render` runs once with the stored model, to find the listener that was
clicked, and once after the listener. Make it cheap and free of side
effects: it reads the model, loads nothing, and sends no mail.
:::

## 2. A form

Declare the fields once, as constants: a name (the field's id and form name),
a label, a kind, and how to read the value from a `Customer`. A
`FormBinding` groups them; `ofRecord` names the record they belong to, so
the binding can build one.

```java
static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::name).required();
static final FormField<Customer, String> EMAIL = FormField.text("email", "E-mail", Customer::email).required();
static final FormField<Customer, BigDecimal> CREDIT_LIMIT =
        FormField.decimal("creditLimit", "Credit limit", Customer::creditLimit);
static final FormBinding<Customer> FORM = FormBinding.ofRecord(Customer.class, NAME, EMAIL, CREDIT_LIMIT);
```

The form shows an object of the model. Here it is a draft of the new
customer:

```java
public static class Model {
    List<Customer> customers;
    Customer draft = Customer.blank();
}
```

`form(FORM, model.draft)` builds the `UiForm` showing the draft, and the
*Create* listener reads it back:

```java
UiForm form = form(FORM, model.draft)
        .action(on(UiAction.primary("Create")).click(e ->
                FORM.writeRecordIfValid(e, model.draft).ifPresent(customer -> {
                    customers.save(customer.withId(UUID.randomUUID()));
                    model.draft = Customer.blank();
                    load(model);
                    toast(UiToast.success("Customer created."));
                })));
```

`writeRecordIfValid` reads the fields from the event, converts them and
checks the rules. When everything passes it returns a new `Customer` built
from the values, taking what has no field (the id, the tier) from the draft.
Otherwise it returns empty, and the form shows the messages next to what the
user typed — text that is no number stays in the field as typed. You keep no
form state of your own for that: the framework keeps the input that did not
reach the object yet, with the page.

**A valid submit drops that input.** The form then shows its object again.
So write what the user entered into the model when it is valid — here the
listener saves it and puts a fresh draft there, and the form empties. A
listener that saved without changing `model.draft` would show the old draft
again.

With the values in hand instead of a record, `submit` returns them typed:

```java
FORM.submit(e).ifPresent(v -> customers.save(new Customer(UUID.randomUUID(),
        v.get(NAME), v.get(EMAIL), "standard", v.get(CREDIT_LIMIT))));
```

`v.get(CREDIT_LIMIT)` is a `BigDecimal`. `toast(...)` is an intent for this
one answer, not a return value. The form's id is the draft's place in the
model, `draft`; the fields are `name`, `email` and `creditLimit`; the button
is `create-action`, so its event posts to `/sui/s/<instance id>/create-action/click`.
No hidden fields, and no reading of request parameters.

## 3. Form errors

From here on the fields live in their own class, `CustomerFields`, because
the dialog, the component and the table will all use them. Rules are chained
onto the field:

```java
public static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::name)
        .required("Enter a name.")
        .minLength(2)
        .maxLength(60)
        .check(name -> !Character.isDigit(name.charAt(0)), "A name does not start with a digit.");

public static final FormField<Customer, String> EMAIL = FormField.text("email", "E-mail", Customer::email)
        .required()
        .pattern("[^@\\s]+@[^@\\s]+\\.[A-Za-z]{2,}", "Enter an e-mail address.");

public static final FormField<Customer, String> TIER = FormField.select("tier", "Tier", Customer::tier, TIERS)
        .required();

public static final FormField<Customer, BigDecimal> CREDIT_LIMIT =
        FormField.decimal("creditLimit", "Credit limit", Customer::creditLimit)
                .min(BigDecimal.ZERO)
                .max(new BigDecimal("100000"), "At most 100,000.");
```

Rules that look at several fields go on the binding. They run once every
field is valid. With a field, the message goes under that field; without
one, it goes above the form.

```java
public static final FormBinding<Customer> FORM = FormBinding.ofRecord(Customer.class, NAME, EMAIL, TIER, CREDIT_LIMIT)
        .check(CREDIT_LIMIT, v -> !"premium".equals(v.get(TIER)) || v.get(CREDIT_LIMIT) != null,
                "Premium customers need a credit limit.")
        .check(v -> !"standard".equals(v.get(TIER)) || v.get(CREDIT_LIMIT) == null
                        || v.get(CREDIT_LIMIT).compareTo(new BigDecimal("10000")) <= 0,
                "Standard customers have a limit of at most 10,000. Make the customer premium or lower the limit.");
```

What the user sees, under the field unless noted:

| Input | Message |
|---|---|
| Name empty | *Enter a name.* (the default would be *Required.*) |
| Name `A` | *At least 2 characters.* |
| Name `9x` | *A name does not start with a digit.* |
| E-mail `nope` | *Enter an e-mail address.* |
| Credit limit `abc` | *Enter a number.* `abc` stays in the field as typed. |
| Credit limit `-5` | *Must be at least 0.* |
| Credit limit `200000` | *At most 100,000.* |
| Tier `gold` (not an option) | *Pick one of the options.* |
| Premium, no limit | *Premium customers need a credit limit.* |
| Standard, limit `20000` | Above the form: *Standard customers have a limit of at most 10,000. …* |

Every rule except `required` lets an empty field pass, so an empty credit
limit is fine for a standard customer. Each field shows its first failing
rule.

Some errors only the application can know, after a valid submit. A
duplicate e-mail address is one: put the message on the form with the same
event, and return without changing the model:

```java
FORM.writeRecordIfValid(e, model.draft).ifPresent(customer -> {
    if (customers.emailTaken(customer.email(), null)) {
        FORM.fieldError(e, EMAIL, "Another customer has this e-mail address.");
        return;
    }
```

The form keeps what was typed and shows the message under *E-mail*. The next
submit clears all messages and checks again. For a message that belongs to
no single field, use `FORM.formError(e, ...)`.

## 4. A dialog

The form moves into a dialog. What is typed into it belongs to the page, so
the model keeps a draft, as in step 3:

```java
public static class Model {
    List<Customer> customers;
    Customer draft = Customer.blank();
}
```

`dialog(title, content)` in `render` declares the dialog and returns it; it
is placed in the tree like any node and shows nothing yet. A listener opens
it with `openDialog(...)`:

```java
@Override
protected UiNode render(Model model) {
    UiStack list = UiStack.of("customer-list");
    model.customers.forEach(c -> list.child(UiText.of("customer-" + c.id(), c.name() + " · " + c.email())));
    UiDialog newCustomer = dialog("New customer", newCustomerForm(model));
    return UiStack.of(
            on(UiAction.primary("New customer")).click(e -> {
                model.draft = Customer.blank();
                openDialog(newCustomer);
            }),
            list,
            newCustomer);
}

private UiForm newCustomerForm(Model model) {
    return form(FORM, model.draft)
            .action(on(UiAction.primary("Create")).click(e ->
                    FORM.writeRecordIfValid(e, model.draft).ifPresent(customer -> create(model, customer))))
            .action(on(UiAction.secondary("Cancel")).click(e -> closeDialog()));
}

private void create(Model model, Customer customer) {
    customers.save(customer.withId(UUID.randomUUID()));
    closeDialog();
    load(model);
    toast(UiToast.success("Customer created."));
}
```

*New customer* puts a blank draft into the model and opens the dialog —
with *Standard* already selected, because `Customer.blank()` says so.
*Cancel* closes it, and the answer is a `REMOVE` of the dialog. A valid
*Create* saves, closes and reloads the list: the answer appends the new
customer and removes the dialog. An invalid one keeps the dialog open, with
the messages from step 3 in it.

`closeDialog()` without an argument closes the dialog the clicked control
sits in, which is what a button inside a dialog needs: the form is built
before the dialog exists, so it cannot name it. From anywhere else, name
it: `closeDialog(newCustomer)`. The ×, a click on the backdrop and Escape
close a dialog by themselves, with or without JavaScript; to hear about it,
add `on(dialog(...)).close(e -> ...)`.

Render declares, listeners act: a dialog that `render` did not declare
cannot be opened (`openDialog` fails at once), and one that a later render
no longer declares is closed. Whether a dialog is open is stored next to the
model, so a reload of the page shows it again with what was typed, and
another node of a cluster renders the same. The dialog's id comes from its
title, `new-customer-dialog`; the form's ids stay as they were
(`create-action`, `cancel-action`).

## 5. Turning the form into a component

The same form should serve "new customer" and "edit customer" and, later,
be opened from the table. A part with its own listeners is a
`SuiComponent<T>`. Its model is the part of the page's model it shows — here
simply the `Customer`:

```java
/** The customer form as a component: shows the customer it is given, tells its page when it was saved or cancelled. */
public class CustomerEditComponent extends SuiComponent<Customer> {

    final Event<Customer> saved = event();
    final Event<Customer> cancelled = event();

    private final CustomerRepository customers;

    public CustomerEditComponent(CustomerRepository customers) {
        this.customers = customers;
    }

    @Override
    protected UiNode render(Customer customer) {
        return form(FORM, customer)
                .action(on(UiAction.primary(customer.id() == null ? "Create" : "Save")).click(e ->
                        FORM.writeRecordIfValid(e, customer).ifPresent(changed -> save(e, changed))))
                .action(on(UiAction.secondary("Cancel")).click(e -> cancelled.fire(customer)));
    }

    private void save(UiEvent e, Customer changed) {
        if (customers.emailTaken(changed.email(), changed.id())) {
            FORM.fieldError(e, EMAIL, "Another customer has this e-mail address.");
            return;
        }
        saved.fire(changed);
    }
}
```

The page creates the component in `render`, where it is used, listens to
its events right there, and declares the dialog that shows it:

```java
var editor = new CustomerEditComponent(customers);
on(editor.saved, customer -> {
    save(customer.id() == null ? customer.withId(UUID.randomUUID()) : customer);
    closeDialog(editor);
    reload(model);
});
on(editor.cancelled, customer -> closeDialog(editor));
```

```java
return UiStack.of(tabs, dialog("Customer", editor));
```

and *New customer* opens it with a blank customer:

```java
.action(on(UiAction.primary("New customer")).click(e -> openDialog(editor, Customer.blank())))
```

- **Down: the dialog's model.** `openDialog(editor, customer)` opens the
  dialog with that customer as the component's model. The page's model no
  longer holds the customer in the dialog: the dialog keeps it itself, next
  to the page's model, until it is closed. *All fields* in the table
  (step 6) opens it with an existing customer, and the same component edits
  it.
- **Up: events.** `final Event<Customer> saved = event();` declares one;
  `saved.fire(changed)` in a listener of the component calls the page's
  `on(editor.saved, …)`, in the same event. The listener is a lambda in
  `render`, so it sees `model` directly, and a change it makes shows in the
  same answer.
- **Ids from the dialog.** The dialog is named after its component's class,
  `CustomerEditComponent` without `Component`, so its id is
  `customer-edit-dialog` and the component's ids get the prefix
  `customer-edit`: the form is `customer-edit.form`, the fields
  `customer-edit.name`, `customer-edit.email`, …, the buttons
  `customer-edit.create-action` and `customer-edit.cancel-action`. The
  component's listeners still read the fields by their own names, so
  `FORM.writeRecordIfValid(e, customer)` works unchanged. Two dialogs
  showing one component class need a name each: `dialog("other", "Customer", other)`.
  The title may follow the model: `dialog(c -> c.id() == null ? "New customer" : "Edit customer", editor)`.

The component is created anew on every render. That costs nothing and is
the point: it has no state of its own, only collaborators (here the
repository), and what it shows comes from the model it is given.

[Components: wiring parent and child](./stateful-components.md) explains
these wires one by one, with nested children, lists of children, and how the
path is found.

## 6. A table

The list becomes a table. A `TableBinding` declares it once: the row id, the
columns, and the page size. `TableColumn.editable(field)` makes a column
from a `FormField`, so the column can be edited in the row with the same
kind, rules and messages. `editWith(FORM)` brings the form's rules across
fields along:

```java
static final TableBinding<Customer> CUSTOMER_TABLE = TableBinding.of(c -> c.id().toString(),
                TableColumn.editable(NAME).sortable(),
                TableColumn.editable(EMAIL),
                TableColumn.editable(TIER).sortable(),
                TableColumn.editable(CREDIT_LIMIT).sortable())
        .editWith(FORM)
        .pageSize(5);
```

The model gets a `TableState` with the page, the sort and the row being
edited, and the page of rows the table shows:

```java
public static class Model {
    String tab = "tab-list";
    TableState table = new TableState();
    TablePage<Customer> customers;
    long premium;
}
```

`CUSTOMER_TABLE.load(state, source)` loads the page the state asks for: the
source gets `(offset, limit, sort)` and returns the items and the total.
`initialModel` calls it through `reload`, and so does every listener that
changes the rows:

```java
@Override
protected Model initialModel(RouteParams params) {
    Model model = new Model();
    model.tab = params.query("tab", "tab-list");
    reload(model);
    return model;
}
```

```java
private void reload(Model model) {
    model.customers = CUSTOMER_TABLE.load(model.table, (offset, limit, sort) ->
            new TablePage<>(customers.find(sort, offset, limit), customers.count()));
    model.premium = customers.countPremium();
}
```

In `render`, `table(...)` shows the rows of the model. It takes `reload` for
its own listeners, and a handler for a row's *Save*. `render` passes the
editor of step 5 along, so the buttons can open its dialog:

```java
private UiNode customerTable(Model model, CustomerEditComponent editor) {
    return table(CUSTOMER_TABLE, model.table, model.customers, () -> reload(model), this::saveRow)
            .title("Customers (" + model.customers.total() + ")")
            .action(on(UiAction.primary("New customer")).click(e -> openDialog(editor, Customer.blank())))
            .rowAction(onRow(UiAction.secondary("All fields")).click(e ->
                    customers.byId(UUID.fromString(e.rowId())).ifPresent(customer -> openDialog(editor, customer))))
            .rowAction(onRow(UiAction.danger("Delete").confirm("Delete this customer?")).click(e -> {
                customers.delete(UUID.fromString(e.rowId()));
                toast(UiToast.success("Customer deleted."));
                reload(model);
            }));
}
```

What you get without writing it:

- **Sorting.** A click on a sortable header sets the sort in `model.table`,
  goes back to page 1, calls `reload`, and shows the marker. The source gets
  a `TableSort` (`sort.column()` is the column's name, `sort.descending()`),
  or `null` while unsorted. In SQL, map the column name to an `ORDER BY` you
  allow.
- **Paging.** With more than five customers, the pagination footer appears,
  bound to `model.table`. Call `.loadMore()` on the binding instead, and a
  *Load more* button (`table-more`) adds the next five rows, with a patch
  that only appends them.
- **Row actions.** `onRow(action).click(...)` binds one listener for all
  rows. `e.rowId()` says which row. *All fields* opens the step 5 dialog
  for that customer, so the component now serves "new" and "edit".
- **Editing in the row.** The editable columns add an *Edit* button per
  row. It turns that row's editable cells into the fields, with *Save* and
  *Cancel*. Errors show in the cell with the input kept. A valid *Save*
  calls the handler with the row and the typed values, then `reload`:

```java
private void saveRow(EditedRow row, FormValues values) {
    UUID id = UUID.fromString(row.id());
    if (customers.emailTaken(values.get(EMAIL), id)) {
        row.fieldError(EMAIL.name(), "Another customer has this e-mail address.");
        return;
    }
    customers.byId(id).ifPresentOrElse(
            customer -> save(FORM.writeRecord(values, customer)),
            () -> toast(UiToast.warn("This customer was deleted meanwhile.")));
}
```

A message put on the `EditedRow` keeps the row in edit mode, just like
`fieldError` in the dialog. After a valid save, the answer is one `MERGE` of
that row. The table's id is the place of its `TableState` in the model,
`table`; its buttons are `table-edit`, `table-save` and `table-cancel`, the
fields of the edited row `table.name`, `table.email`, …. The row actions are
`all-fields-action` and `delete-action`, posted with `?row=<row id>`.

Every listener that changes the customers ends with `reload(model)`: the
editor's `saved` (step 5), *Delete*, and — called by the table — a row's
*Save*. A click that changes nothing of the rows, like *All fields*, loads
nothing.

Two things to know. **The form's rules apply in a row** through
`editWith(FORM)`: *Standard, limit 20000* is refused in the row as in the
dialog. A row has only its editable columns, so a rule that reads a field
the table does not edit is skipped there, and a message for the whole form
shows on the row's first editable cell. Also, editing in the row **needs
the SPA**, because a `<form>` cannot span a table row's cells. Without
JavaScript, sorting, paging and *Load more* work, but editing does not.

## 7. Tab state

"Tabs" means two things here, and both are model.

### a. Tabs inside the page

The core has a tab element: `UiSection` with one `UiSectionEntry` per tab
(see [Section](./elements/section.md)). The browser switches panels by itself,
with every panel in the page. To make the selected tab survive a reload,
keep it in the model, record it with a listener on each tab, and render
`initialSection` from it:

```java
UiSection tabs = UiSection.of("customer-tabs", null).initialSection(model.tab)
        .section(on(UiSectionEntry.of("tab-list", "Customers", customerTable(model, editor)))
                .click(e -> model.tab = "tab-list"))
        .section(on(UiSectionEntry.of("tab-summary", "Summary", summary(model)))
                .click(e -> model.tab = "tab-summary"));
```

The panel switches at once in the browser. The click also tells the view,
and the answer is a single `MERGE` of `initialSection`. Because every panel is
rendered on every render, nothing in a hidden tab is lost by switching: the
table keeps its sort and page in `model.table` while *Summary* is shown. The
summary reads its numbers from the model, which `reload` filled:

```java
private static UiNode summary(Model model) {
    return UiStack.of(
            UiText.of(model.customers.total() + " customers"),
            UiText.of(model.premium + " of them premium"));
}
```

`initialModel` (step 6) reads the tab from the address, so
`/customers?tab=tab-summary` opens on the summary.

### b. Browser tabs

Each browser tab is its own instance of the view. `GET /customers` creates
one and lands on `/customers?_v=<id>`, and from then on the address names
that instance:

- **A reload keeps everything**: the tab, the sort, an open dialog with what
  was typed in it.
- **Two tabs never share a model.** A second tab on `/customers` gets a new
  `_v`. An instance is bound to its owner, so the same address in another
  browser opens a fresh instance.
- **With the state in the client** (step 8), the address stays
  `/customers`, and a reload starts again from `initialModel`.

A change made in one tab reaches the others through **push**. A `Topic`
names the change, declared once on the page:

```java
/** What a change to the customers is published as. */
public static final Topic CUSTOMERS = Topic.of("customers");
```

The page listens to it in `render`, next to its component's events — the
same `on`, for something that comes from elsewhere — and says what to do:
since the rows are in the model, load them anew:

```java
on(CUSTOMERS, () -> reload(model));
```

The application announces changes, here whenever the repository saves or
deletes (from step 1):

```java
customers.onChange(() -> views.publish(CustomersPage.CUSTOMERS));
```

`publish` tells every open page that listens to `CUSTOMERS`, over a stream
the SPA opens by itself; the page fires the topic's event
(`/sui/s/…/sui-topic/customers`), and only the listeners of that topic run.
They run on a reload of the page, too, since it may have missed a publish
while it was closed.

The page then gets the usual patch: a deleted customer is a `REMOVE` of its
row, and the counts in *Summary* change with a `MERGE`. With the state on
the server, what a user is typing in another field survives the push. See
[Push](./stateful-views.md#push) for the details and limits.

## 8. Where the state lives

The view class does not change. One setting on the endpoint decides:

```java
return new SuiViewEndpoint(SuiViewSettings.defaults()
                .withStateLocation(SuiViewSettings.StateLocation.CLIENT)
                .withClientStateKey(key),                 // ≥ 32 random bytes, the same on every node
        new InMemoryViewStateStore(), new ObjectMapper())
        .register(() -> new CustomersPage(customers));
```

| | `SERVER` (default) | `CLIENT` |
|---|---|---|
| Kept in | a `ViewStateStore` on the server; the browser holds the id | a signed packet the browser sends back with every event |
| Reload | keeps the model | starts from `initialModel` |
| Without JavaScript | works | does not |
| Cluster | needs a shared store | needs only the same key on every node |
| Push | a patch; typed input survives | the whole page; unsent input is lost |
| Size | no cap | 4096 bytes encoded, more is an error |

What is kept is the model as JSON, the input of forms that did not reach
their object yet, and the open dialogs with their models:

```json
{"model":{"tab":"tab-list","table":{…},"customers":{…},"premium":3},
 "dialogs":{"customer-edit":{"id":"3e34…","name":"Ada Lovelace","email":"ada@example.com","tier":"premium","creditLimit":5000}}}
```

This page's model is a tab name, a `TableState`, five customers and two
counts: as a client packet, about 700 bytes, and about 750 while the dialog
shows a customer.

**When the rows get too many for the packet**, the error says what to do:
*mark the model's fields with loaded data transient and fill them in
beforeRender, keep fewer rows in it, or keep the state on the server.* A
`transient` field is not stored; `beforeRender` fills it before every
render. The listeners then only change the choice, and nothing calls
`reload` — the topic's listener has nothing left to do, but it is still
declared, because a page is pushed to only for the topics it listens to:

```java
public static class Model {
    TableState table = new TableState();
    transient TablePage<Customer> customers;
}

@Override
protected Model initialModel(RouteParams params) {
    return new Model();
}

@Override
protected void beforeRender(Model model) {
    model.customers = CUSTOMER_TABLE.load(model.table, (offset, limit, sort) ->
            new TablePage<>(customers.find(sort, offset, limit), customers.count()));
}

@Override
protected UiNode render(Model model) {
    on(CustomersPage.CUSTOMERS);              // pushed to; nothing to load: beforeRender reads the rows
    return table(CUSTOMER_TABLE, model.table, model.customers)
            .title("Customers (" + model.customers.total() + ")");
}
```

The price is the loading: an event renders twice (step 1), and each render
reads the rows. How often the data source is asked, the same in both state
locations:

| | open | click that changes no rows | sort | push |
|---|---|---|---|---|
| rows stored in the model, loaded by the listeners | 1 | 0 | 1 | 1 |
| rows `transient`, read in `beforeRender` | 1 | 2 | 2 | 2 |

So keep the rows in the model, and switch a field to `transient` when the
packet or the store gets too big for it. With `transient` rows and the state
in the client, a change of the data answers with the whole page.

:::danger Nothing secret in the state
The client packet is signed, not encrypted. The user can read every field
of the model (but not change it). Keep ids, choices and what the page shows
anyway there, never passwords, tokens or data the user must not see.
:::

More in [Where the state lives](./stateful-views.md#where-the-state-lives).

## 9. Two-way binding

So far the forms showed records, and a valid submit built a new one. A
binding can also write into a bean. Give each field a setter next to its
getter:

```java
public class CustomerBean {

    private String name = "";
    private String email = "";
    private BigDecimal creditLimit;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public BigDecimal getCreditLimit() { return creditLimit; }
    public void setCreditLimit(BigDecimal creditLimit) { this.creditLimit = creditLimit; }
}
```

```java
static final FormField<CustomerBean, String> NAME =
        FormField.text("name", "Name", CustomerBean::getName, CustomerBean::setName).required();
static final FormField<CustomerBean, String> EMAIL =
        FormField.text("email", "E-mail", CustomerBean::getEmail, CustomerBean::setEmail).required();
static final FormField<CustomerBean, BigDecimal> CREDIT_LIMIT = FormField.decimal("creditLimit", "Credit limit",
        CustomerBean::getCreditLimit, CustomerBean::setCreditLimit).min(BigDecimal.ZERO);
static final FormBinding<CustomerBean> FORM = FormBinding.of(NAME, EMAIL, CREDIT_LIMIT).validateOnChange();
```

The bean lives in the model, and the form shows it:

```java
public static class Model {
    CustomerBean customer = new CustomerBean();
}
```

```java
return UiStack.of(
        UiText.of("summary", model.customer.getName() + " · " + model.customer.getEmail()),
        form(FORM, model.customer)
                .action(on(UiAction.primary("Save")).click(e -> {
                    if (FORM.writeBeanIfValid(e, model.customer)) {
                        toast(UiToast.success("Customer saved."));
                    }
                })));
```

- **`writeBeanIfValid`** checks every field and every rule first and writes
  only when all pass. On a failure the bean is untouched, and the form shows
  the messages next to what was typed. `writeBean(values, bean)` writes
  values you already have.
- **`validateOnChange()`** checks a field as the user leaves it (in the SPA).
  The browser sends that one field, to `/sui/s/<instance id>/email/change`;
  a valid value goes straight into the bean, so the summary above follows,
  and the answer patches that field and the summary only. Rules across
  fields wait for *Save*.
- A field without a setter is read-only: it is shown, never written.

A record has no setters: `writeRecordIfValid` (since step 2) builds a new
one, and the listener puts it into the model. `ofRecord` checks the fields
against the record's components when the binding is declared: a field of the
wrong type, or one that can be left empty for an `int`, fails at startup,
not on the first save.

## 10. Bean Validation

If the rules already sit on the class as Jakarta Bean Validation
annotations, the form can use them. They live in a module of their own, so
the stateful module stays free of the API:

```xml
<dependency>
    <groupId>ai.mindconnect</groupId>
    <artifactId>mc-semantic-ui-stateful-validation</artifactId>
    <version>0.6.1</version>
</dependency>
<!-- plus a provider, e.g. org.hibernate.validator:hibernate-validator -->
```

The customer is annotated since the start. Bind the form to the class; the
fields carry no rules of their own:

```java
static final Validator VALIDATOR = Validation.byDefaultProvider().configure()
        .messageInterpolator(new ParameterMessageInterpolator()).buildValidatorFactory().getValidator();
```

```java
public static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::name);
public static final FormField<Customer, String> EMAIL = FormField.text("email", "E-mail", Customer::email);
public static final FormField<Customer, String> TIER = FormField.select("tier", "Tier", Customer::tier, TIERS);
public static final FormField<Customer, BigDecimal> CREDIT_LIMIT =
        FormField.decimal("creditLimit", "Credit limit", Customer::creditLimit);

public static final FormBinding<Customer> FORM = BeanValidation.of(VALIDATOR)
        .bind(Customer.class, FormBinding.ofRecord(Customer.class, NAME, EMAIL, TIER, CREDIT_LIMIT));
```

The editor of step 5 works unchanged with this `FORM`. What comes from the
annotations:

| | |
|---|---|
| Messages | each field is checked by its property's constraints when it is submitted or left; *A*, `nope` and `200000` give *size must be between 2 and 60*, *must be a well-formed email address* and *must be less than or equal to 100000* |
| `required` | from `@NotNull`, `@NotBlank`, `@NotEmpty`, `@AssertTrue`, `@Size(min ≥ 1)` — the browser marks the field |
| `min` / `max` | from `@Min`, `@Max`, `@DecimalMin`, `@DecimalMax` on number fields |
| Class-level constraints | run on `writeBeanIfValid` / `writeRecordIfValid`, after the fields; a message naming a property goes under that field, others above the form |

`BeanValidation.of(validator)` takes groups, too. `ParameterMessageInterpolator`
spares you an Expression Language implementation; it cannot evaluate the
expression in the default messages of `@DecimalMin` and `@DecimalMax`, so
prefer `@Min`/`@Max` or give a message. A table is bound the same way:
`BeanValidation.of(VALIDATOR).bind(Customer.class, CUSTOMER_TABLE)`, or
through `editWith(FORM)` with a bound form.

## 11. The whole thing

`Customer.java` is the record from the [top](./stateful-tutorial.md).

`CustomerFields.java`

```java
/** The customer's fields, declared once: used by the dialog's form and by the table's row editing. */
public final class CustomerFields {

    static final List<UiField.Option> TIERS = List.of(
            UiField.Option.of("standard", "Standard"),
            UiField.Option.of("premium", "Premium"));

    public static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::name)
            .required("Enter a name.")
            .minLength(2)
            .maxLength(60)
            .check(name -> !Character.isDigit(name.charAt(0)), "A name does not start with a digit.");

    public static final FormField<Customer, String> EMAIL = FormField.text("email", "E-mail", Customer::email)
            .required()
            .pattern("[^@\\s]+@[^@\\s]+\\.[A-Za-z]{2,}", "Enter an e-mail address.");

    public static final FormField<Customer, String> TIER = FormField.select("tier", "Tier", Customer::tier, TIERS)
            .required();

    public static final FormField<Customer, BigDecimal> CREDIT_LIMIT =
            FormField.decimal("creditLimit", "Credit limit", Customer::creditLimit)
                    .min(BigDecimal.ZERO)
                    .max(new BigDecimal("100000"), "At most 100,000.");

    public static final FormBinding<Customer> FORM = FormBinding.ofRecord(Customer.class, NAME, EMAIL, TIER, CREDIT_LIMIT)
            .check(CREDIT_LIMIT, v -> !"premium".equals(v.get(TIER)) || v.get(CREDIT_LIMIT) != null,
                    "Premium customers need a credit limit.")
            .check(v -> !"standard".equals(v.get(TIER)) || v.get(CREDIT_LIMIT) == null
                            || v.get(CREDIT_LIMIT).compareTo(new BigDecimal("10000")) <= 0,
                    "Standard customers have a limit of at most 10,000. Make the customer premium or lower the limit.");

    private CustomerFields() {
    }
}
```

`CustomerEditComponent.java` is the class from [step 5](#5-turning-the-form-into-a-component), unchanged.

`CustomersPage.java`

```java
@SuiRoute("/customers")
public class CustomersPage extends SuiView<CustomersPage.Model> {

    /** What a change to the customers is published as. */
    public static final Topic CUSTOMERS = Topic.of("customers");

    static final TableBinding<Customer> CUSTOMER_TABLE = TableBinding.of(c -> c.id().toString(),
                    TableColumn.editable(NAME).sortable(),
                    TableColumn.editable(EMAIL),
                    TableColumn.editable(TIER).sortable(),
                    TableColumn.editable(CREDIT_LIMIT).sortable())
            .editWith(FORM)
            .pageSize(5);

    public static class Model {
        String tab = "tab-list";
        TableState table = new TableState();
        TablePage<Customer> customers;
        long premium;
    }

    private final CustomerRepository customers;

    public CustomersPage(CustomerRepository customers) {
        this.customers = customers;
    }

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.tab = params.query("tab", "tab-list");
        reload(model);
        return model;
    }

    private void reload(Model model) {
        model.customers = CUSTOMER_TABLE.load(model.table, (offset, limit, sort) ->
                new TablePage<>(customers.find(sort, offset, limit), customers.count()));
        model.premium = customers.countPremium();
    }

    @Override
    protected UiNode render(Model model) {
        title("Customers");
        on(CUSTOMERS, () -> reload(model));
        var editor = new CustomerEditComponent(customers);
        on(editor.saved, customer -> {
            save(customer.id() == null ? customer.withId(UUID.randomUUID()) : customer);
            closeDialog(editor);
            reload(model);
        });
        on(editor.cancelled, customer -> closeDialog(editor));
        UiSection tabs = UiSection.of("customer-tabs", null).initialSection(model.tab)
                .section(on(UiSectionEntry.of("tab-list", "Customers", customerTable(model, editor)))
                        .click(e -> model.tab = "tab-list"))
                .section(on(UiSectionEntry.of("tab-summary", "Summary", summary(model)))
                        .click(e -> model.tab = "tab-summary"));
        return UiStack.of(tabs, dialog("Customer", editor));
    }

    private UiNode customerTable(Model model, CustomerEditComponent editor) {
        return table(CUSTOMER_TABLE, model.table, model.customers, () -> reload(model), this::saveRow)
                .title("Customers (" + model.customers.total() + ")")
                .action(on(UiAction.primary("New customer")).click(e -> openDialog(editor, Customer.blank())))
                .rowAction(onRow(UiAction.secondary("All fields")).click(e ->
                        customers.byId(UUID.fromString(e.rowId())).ifPresent(customer -> openDialog(editor, customer))))
                .rowAction(onRow(UiAction.danger("Delete").confirm("Delete this customer?")).click(e -> {
                    customers.delete(UUID.fromString(e.rowId()));
                    toast(UiToast.success("Customer deleted."));
                    reload(model);
                }));
    }

    private void saveRow(EditedRow row, FormValues values) {
        UUID id = UUID.fromString(row.id());
        if (customers.emailTaken(values.get(EMAIL), id)) {
            row.fieldError(EMAIL.name(), "Another customer has this e-mail address.");
            return;
        }
        customers.byId(id).ifPresentOrElse(
                customer -> save(FORM.writeRecord(values, customer)),
                () -> toast(UiToast.warn("This customer was deleted meanwhile.")));
    }

    private void save(Customer customer) {
        customers.save(customer);
        toast(UiToast.success("Customer saved."));
    }

    private static UiNode summary(Model model) {
        return UiStack.of(
                UiText.of(model.customers.total() + " customers"),
                UiText.of(model.premium + " of them premium"));
    }
}
```

`CustomersApp.java`

```java
public final class CustomersApp {

    public static void main(String[] args) throws Exception {
        var customers = new CustomerRepository();
        var views = new SuiViewEndpoint()
                .register(() -> new CustomersPage(customers));
        customers.onChange(() -> views.publish(CustomersPage.CUSTOMERS));

        var document = new SuiHtmlDocument(new SuiServerRenderer());
        var withSpa = new SuiHtmlDocument.Options(null, "/spa/spa-bootstrap.js", null);

        var router = new UiRouter().add(views);
        try (var server = UiHttpServer.on(router)
                .port(9193)
                .html(page -> document.render(page, withSpa))
                .start()) {
            System.out.println("http://localhost:" + server.port() + "/customers");
            Thread.currentThread().join();
        }
    }
}
```

<details>
<summary><code>CustomerRepository.java</code> (in memory, for the tutorial)</summary>

```java
/** In memory, for the tutorial; a real one queries a database with offset, limit and order. */
public class CustomerRepository {

    private final Map<UUID, Customer> customers = new LinkedHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public CustomerRepository() {
        String[][] seed = {
                {"Ada Lovelace", "ada@example.com", "premium", "5000"},
                {"Alan Turing", "alan@example.com", "standard", "1000"},
                {"Grace Hopper", "grace@example.com", "premium", "8000"},
                {"Edsger Dijkstra", "edsger@example.com", "standard", "500"},
                {"Barbara Liskov", "barbara@example.com", "standard", "2500"},
                {"Donald Knuth", "don@example.com", "premium", "12000"},
                {"Margaret Hamilton", "margaret@example.com", "standard", "3000"},
        };
        for (String[] c : seed) {
            UUID id = UUID.nameUUIDFromBytes(c[1].getBytes());
            customers.put(id, new Customer(id, c[0], c[1], c[2], new BigDecimal(c[3])));
        }
    }

    public synchronized List<Customer> all() {
        return List.copyOf(customers.values());
    }

    public synchronized List<Customer> find(TableSort sort, int offset, int limit) {
        List<Customer> list = new ArrayList<>(customers.values());
        if (sort != null) {
            Comparator<Customer> order = switch (sort.column()) {
                case "name" -> Comparator.comparing(Customer::name);
                case "tier" -> Comparator.comparing(Customer::tier);
                case "creditLimit" -> Comparator.comparing(Customer::creditLimit,
                        Comparator.nullsFirst(Comparator.naturalOrder()));
                default -> throw new IllegalArgumentException(sort.column());
            };
            list.sort(sort.descending() ? order.reversed() : order);
        }
        return list.stream().skip(offset).limit(limit).toList();
    }

    public synchronized long count() {
        return customers.size();
    }

    public synchronized long countPremium() {
        return customers.values().stream().filter(c -> c.tier().equals("premium")).count();
    }

    public synchronized Optional<Customer> byId(UUID id) {
        return Optional.ofNullable(customers.get(id));
    }

    /** Whether another customer than {@code except} has {@code email}. */
    public synchronized boolean emailTaken(String email, UUID except) {
        return customers.values().stream()
                .anyMatch(c -> c.email().equalsIgnoreCase(email) && !c.id().equals(except));
    }

    public void save(Customer customer) {
        synchronized (this) {
            customers.put(customer.id(), customer);
        }
        listeners.forEach(Runnable::run);
    }

    public boolean delete(UUID id) {
        boolean gone;
        synchronized (this) {
            gone = customers.remove(id) != null;
        }
        listeners.forEach(Runnable::run);
        return gone;
    }

    public void onChange(Runnable listener) {
        listeners.add(listener);
    }
}
```

</details>

Imports are left out above. Everything comes from `ai.mindconnect.ui.model`,
`ai.mindconnect.ui.stateful` (with `.store` for the stores of step 8 and
`.validation` for `BeanValidation`), `ai.mindconnect.ui.endpoint` (`UiRouter`,
`UiEndpoints`), `ai.mindconnect.ui.endpoint.jdk` (`UiHttpServer`) and
`ai.mindconnect.ui.ssr`, plus `java.math`, `java.util`,
`jakarta.validation.constraints` and static imports of `CustomerFields`.

### What you did not write

- No controller and no endpoint per button. Every listener is a lambda next
  to its node.
- No patch. Each answer is the difference between two renders, computed
  for you.
- No hidden fields, session attributes or request-parameter parsing.
  The rows, the sort, the page, the row being edited and the selected tab
  are fields of `Model`; the open dialog with its customer, and input that
  did not pass its checks yet, are kept for you.
- No ids to keep apart. A dialog's ids follow its component's class, and buttons are
  named by their labels.
- No validation plumbing. The same `FormField`s and rules check the dialog
  and the row, and keep what the user typed.
- No refresh logic beyond one listener. Another tab's change arrives by
  `on(CUSTOMERS, …)` and `views.publish(CUSTOMERS)`.

### Limits to know

From the [reference](./stateful-views.md):

- **Editing in a row needs the SPA**, works on one row at a time, and is
  dropped (with what was typed) by sorting, paging or editing another row.
- **Row ids are page-wide.** Two tables with the same items need different
  row ids.
- ***Load more* is a button.** There is no loading on scroll yet.
- **A form with several buttons**, without JavaScript, posts to its first
  action. The dialog's *Cancel* would act as *Create* there.
- **State in the client**: at most 4096 bytes encoded; readable by the user;
  a reload starts over; it needs the SPA; a push redraws the whole page.
- **Push** reaches only pages on the same node with the shipped
  `InMemoryPushBus`. There is no push without JavaScript and no polling
  fallback.
- **The in-memory store** loses instances on restart; the file and
  PostgreSQL stores keep them (see [Stores](./stateful-views.md#stores)).
  Idle instances are dropped after 30 minutes; an event on a dropped one
  reopens the route and says so in a toast.
- **The JavaFX client** does not apply patches to list items or table rows
  yet.
- **Bean Validation without Expression Language**: the default messages of
  `@DecimalMin`/`@DecimalMax` contain an expression and come out raw with
  `ParameterMessageInterpolator`; use `@Min`/`@Max` or a message of your
  own. `@Size(max)` is checked on the server only (a field has no
  `maxLength` in the browser), and class-level constraints run on the
  write paths (`writeBeanIfValid`, `writeRecordIfValid`), not on `submit`.
