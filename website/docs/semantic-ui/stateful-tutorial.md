---
title: "Tutorial: a stateful admin page"
sidebar_position: 13
---

# Tutorial: a stateful admin page

This tutorial builds one small admin page for **customers** with the
stateful add-on, step by step: a list, a form with validation, a dialog, a
reusable form component, a sortable table with editing in the row, tabs,
live updates from other tabs, a form that writes into its object, and Bean
Validation. Each step adds one idea and shows the code that
changes. The finished classes are at the [end](#11-the-whole-thing).

It assumes you know Java and have skimmed [Stateful views](./stateful-views.md),
the reference this page links to instead of repeating it. How it works
underneath is described in [How stateful views work](./stateful-architecture.md).
If you know Swing or Vaadin, [Compared with Vaadin and Swing](./stateful-compared.md)
maps what you know onto this model.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful</artifactId>
</dependency>
<!-- and a host: mc-semantic-ui-endpoint-jdk, or mc-semantic-ui-endpoint-spring -->
```

The data is a record and a repository. The repository here keeps the
customers in memory (it is printed in full [at the end](#11-the-whole-thing));
yours queries a database.

```java
public record Customer(UUID id,
                       @NotBlank @Size(min = 2, max = 60) String name,
                       @NotBlank @Email String email,
                       @NotBlank String tier,
                       @Min(0) @Max(100000) BigDecimal creditLimit) {
}
```

The annotations are for [step 10](#10-bean-validation); the steps before it
do not need them.

## 1. A view and its state

A page is a `SuiView<State>`. `State` is a plain class holding what the page
must remember between two clicks; `initialState` makes it when the page is
opened; `render` turns it into a tree with the usual builders.

```java
@SuiRoute("/customers")
public class CustomersView extends SuiView<CustomersView.State> {

    public static class State {
        boolean premiumOnly;
    }

    private final CustomerRepository customers;

    public CustomersView(CustomerRepository customers) {
        this.customers = customers;
    }

    @Override
    protected State initialState(RouteParams params) {
        State s = new State();
        s.premiumOnly = "premium".equals(params.query("tier"));
        return s;
    }

    @Override
    protected UiNode render(State s) {
        UiStack list = UiStack.of("customer-list");
        customers.all().stream()
                .filter(c -> !s.premiumOnly || c.tier().equals("premium"))
                .forEach(c -> list.child(UiText.of("customer-" + c.id(), c.name() + " · " + c.email())));

        return UiStack.of("customers-page")
                .child(on(UiAction.secondary("premium-only", s.premiumOnly ? "Show all" : "Premium only"))
                        .click(e -> s.premiumOnly = !s.premiumOnly))
                .child(list);
    }
}
```

`on(node).click(handler)` binds a Java listener and hands the node back, so it
slots into the builder chain. The handler only changes the state. The
framework renders again, compares the new tree with the one the browser has,
and answers with the difference. A click on *Premium only* comes back as one
`MERGE` for the button's label and one `REMOVE` per customer that left the
list. You wrote no endpoint and no patch.

**What goes into the state.** What the user chose and the server must
remember: a filter, the open tab, the page of a table, a half-filled form.
**Not** the data: the customers are read from the repository in every
render. Collaborators come in through the constructor and are never stored.
The state is kept as JSON, so use plain fields of JSON-able types and keep
it small.

Mount the view on the endpoint framework. With the JDK's own server:

```java
var customers = new CustomerRepository();
var views = new SuiViewEndpoint()
        .register(() -> new CustomersView(customers));
customers.onChange(() -> views.publish(CustomersView.TOPIC));

var router = new UiRouter().add(views);
try (var server = UiHttpServer.on(router)
        .port(9193)
        .html(new SuiHtmlDocument(new SuiServerRenderer())::render)
        .start()) {
    System.out.println("http://localhost:" + server.port() + "/customers");
    Thread.currentThread().join();
}
```

(The `publish` line belongs to step 7; ignore it for now.) With Spring Boot
and `mc-semantic-ui-endpoint-spring`, a `UiEndpoints` bean is mounted by
itself:

```java
@Bean
UiEndpoints customerViews(CustomerRepository customers) {
    return new SuiViewEndpoint().register(() -> new CustomersView(customers));
}
```

`GET /customers` opens an instance of the view and lands on
`/customers?_v=<instance id>`. Every listener posts to
`/sui/s/<instance id>/<node id>/<event>`.

:::warning Ids come from the data
Every node with a listener needs an id, and ids are what the diff matches on.
Derive them from your data (`"customer-" + c.id()`), never from a counter or
a loop index, and keep them unique on the page. An id that changes between
renders turns every click into a `REPLACE`.
:::

:::warning `render` runs twice per event
`render` runs once with the old state, to find the listener that was clicked,
and once after the handler. Make it cheap and free of side effects: read,
don't write, and send no mail from it.
:::

## 2. A form

Declare the fields once, as constants: a name (the field's id and form name),
a label, a kind, and how to read the value from a `Customer`. A
`FormBinding` groups them.

```java
static final FormField<Customer, String> NAME = FormField.text("name", "Name", Customer::name).required();
static final FormField<Customer, String> EMAIL = FormField.text("email", "E-mail", Customer::email).required();
static final FormField<Customer, BigDecimal> CREDIT_LIMIT =
        FormField.decimal("creditLimit", "Credit limit", Customer::creditLimit);
static final FormBinding<Customer> FORM = FormBinding.of(NAME, EMAIL, CREDIT_LIMIT);

public static class State {
    FormState form = FORM.stateOf(null);
}
```

The `FormState` in the state is what the form shows: the input as last sent
and the messages. `FORM.stateOf(customer)` fills it from an object;
`stateOf(null)` gives empty fields. In `render`, `form(...)` builds the
`UiForm`, and the save handler calls `submit`:

```java
UiForm form = form("new-customer", FORM, s.form)
        .action(on(UiAction.primary("create", "Create")).click(e ->
                FORM.submit(e, s.form).ifPresent(v -> {
                    customers.save(new Customer(UUID.randomUUID(),
                            v.get(NAME), v.get(EMAIL), "standard", v.get(CREDIT_LIMIT)));
                    s.form = FORM.stateOf(null);
                    toast(UiToast.success("Customer created."));
                })));
```

`submit` reads the fields from the event, converts them and checks the rules.
When everything passes it returns the typed values, and `v.get(CREDIT_LIMIT)`
is a `BigDecimal`. Otherwise it returns empty and leaves the messages in
`s.form`. `submit` never writes into your object: build a record from the
values, as above, or call a bean's setters — or let the binding write them
([step 9](#9-two-way-binding)). A form over a JavaBean looks the same, with
getter references:

```java
static final FormField<CustomerBean, String> NAME = FormField.text("name", "Name", CustomerBean::getName).required();
static final FormField<CustomerBean, BigDecimal> CREDIT_LIMIT =
        FormField.decimal("creditLimit", "Credit limit", CustomerBean::getCreditLimit);
static final FormBinding<CustomerBean> FORM = FormBinding.of(NAME, CREDIT_LIMIT);

void apply(FormValues v) {
    setName(v.get(NAME));
    setCreditLimit(v.get(CREDIT_LIMIT));
}
```

`toast(...)` is an intent for this one answer, not a return value. Clearing
the form is assigning a fresh `FormState`. No hidden fields, and no reading
of request parameters.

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
one, it goes above the form. (`ofRecord` names the record the fields belong
to, so the binding can also build one — [step 9](#9-two-way-binding).)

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
duplicate e-mail address is one: put the message into the form state
yourself and leave the dialog open:

```java
if (customers.emailTaken(v.get(EMAIL), s.customerId)) {
    s.form.fieldError(EMAIL, "Another customer has this e-mail address.");
    return;
}
```

The next `submit` clears all messages and checks again. For a message
that belongs to no single field, use `s.form.formError(...)`.

## 4. A dialog

A dialog is state, too. The state holds the dialog's form state, and
`null` means closed. `render` declares the dialog with `dialog(...)` when
the state says it is open:

```java
public static class State {
    FormState newCustomer;     // null = dialog closed
}
```

```java
@Override
protected UiNode render(State s) {
    if (s.newCustomer != null) dialog(newCustomerDialog(s));

    UiStack list = UiStack.of("customer-list");
    customers.all().forEach(c -> list.child(UiText.of("customer-" + c.id(), c.name() + " · " + c.email())));
    return UiStack.of("customers-page")
            .child(on(UiAction.primary("new", "New customer"))
                    .click(e -> s.newCustomer = FORM.stateOf(null).input(TIER, "standard")))
            .child(list);
}

private UiDialog newCustomerDialog(State s) {
    UiForm form = form("new-customer", FORM, s.newCustomer)
            .action(on(UiAction.primary("create", "Create"))
                    .click(e -> FORM.submit(e, s.newCustomer).ifPresent(v -> create(s, v))))
            .action(on(UiAction.secondary("cancel", "Cancel"))
                    .click(e -> s.newCustomer = null));
    return on(UiDialog.withId("new-customer-dialog", "New customer", form))
            .close(e -> s.newCustomer = null);
}
```

*New customer* sets the field, and the answer is an `APPEND` of the dialog.
*Cancel* clears it, and the answer is a `REMOVE`. What was typed is gone
with the form state. A valid *Create* saves and clears the field, and the
answer removes the dialog and appends the new customer to the list. An
invalid one keeps the dialog open, with the messages from step 3 in it.
`FormState.input(TIER, "standard")` pre-selects a value in a fresh form,
spelled as the field spells it.

The ×, a click on the backdrop and Escape are an event like *Cancel*:
`on(dialog).close(...)` clears the state, and the answer removes the dialog.
Without JavaScript the × posts the same event. A dialog declared without a
close listener cannot be closed by the user alone: the × asks, the view
renders it again, and it stays — so the screen never disagrees with the
state.

There is no `dialog.open()` because nothing has to be remembered besides the
state. A reload of the page shows the dialog again with the same input, and
another node of a cluster renders the same dialog from the same state.

## 5. Turning the form into a component

The same form should serve "new customer" and "edit customer" and, later,
be opened from the table. A part with its own state and listeners is a
`SuiComponent<State>`:

```java
public class CustomerForm extends SuiComponent<CustomerForm.State> {

    public static class State {
        UUID customerId;          // null = a new customer
        FormState form;

        public static State forNewCustomer() {
            State s = new State();
            s.form = FORM.stateOf(null).input(TIER, "standard");
            return s;
        }

        public static State forCustomer(Customer customer) {
            State s = new State();
            s.customerId = customer.id();
            s.form = FORM.stateOf(customer);
            return s;
        }

        boolean isNew() {
            return customerId == null;
        }
    }

    private final CustomerRepository customers;
    private Runnable saved = () -> { };
    private Runnable cancelled = () -> { };

    public CustomerForm(CustomerRepository customers) {
        this.customers = customers;
    }

    public CustomerForm onSaved(Runnable listener) {
        this.saved = listener;
        return this;
    }

    public CustomerForm onCancelled(Runnable listener) {
        this.cancelled = listener;
        return this;
    }

    @Override
    protected UiNode render(State s) {
        return form("form", FORM, s.form)
                .action(on(UiAction.primary(id("save"), s.isNew() ? "Create" : "Save"))
                        .click(e -> FORM.submit(e, s.form).ifPresent(v -> save(s, v))))
                .action(on(UiAction.secondary(id("cancel"), "Cancel"))
                        .click(e -> cancelled.run()));
    }

    private void save(State s, FormValues v) {
        if (customers.emailTaken(v.get(EMAIL), s.customerId)) {
            s.form.fieldError(EMAIL, "Another customer has this e-mail address.");
            return;
        }
        UUID id = s.isNew() ? UUID.randomUUID() : s.customerId;
        customers.save(new Customer(id, v.get(NAME), v.get(EMAIL), v.get(TIER), v.get(CREDIT_LIMIT)));
        toast(UiToast.success(s.isNew() ? "Customer created." : "Customer saved."));
        saved.run();
    }
}
```

The view keeps the component's state as a field of its own and places it
with `child(name, state, component)`:

```java
private UiDialog editorDialog(State s) {
    UiNode form = child("editor", s.editor, new CustomerForm(customers)
            .onSaved(() -> s.editor = null)
            .onCancelled(() -> s.editor = null));
    return on(UiDialog.withId("customer-dialog", s.editor.isNew() ? "New customer" : "Edit customer", form))
            .close(e -> s.editor = null);
}
```

- **One state tree.** `s.editor` is a `CustomerForm.State` in the view's
  `State`. The view creates it (`forNewCustomer()` or `forCustomer(c)`),
  and setting it to `null` removes the component and closes the dialog.
- **Ids.** `child("editor", …)` gives the component the namespace `editor`.
  `id("save")` becomes `editor.save`, and the fields become `editor.name`,
  `editor.email` and so on. The component's handlers still read them by the
  local name, so `FORM.submit(e, s.form)` works unchanged.
- **Upwards** by plain callbacks. The component is made new in every
  render, so the parent sets `onSaved`/`onCancelled` right there. A callback
  that changes the parent's state shows in the same answer.

[Components: wiring parent and child](./stateful-components.md) explains
these wires one by one, with nested children and lists of children.

:::warning In a component, every id goes through `id(...)`
Node ids, dialog ids and `payload(...)` targets all go through `id(...)`.
`form(...)` and `table(...)` do it for their fields and columns. A listener
bound to an id that did not come from `id(...)` is refused with an error
naming it. That is what lets the same component sit on a page twice.
:::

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

The state gets a `TableState` with the page, the sort and the row being
edited:

```java
public static class State {
    String tab = "tab-list";
    TableState table = new TableState();
    CustomerForm.State editor;     // null = dialog closed
}
```

In `render`, `table(...)` takes a data source that loads **one page**:
`(offset, limit, sort)` in, the items and the total out.

```java
private UiNode customerTable(State s) {
    BoundTable table = table("customers", CUSTOMER_TABLE, s.table, (offset, limit, sort) ->
                    new TableDataSource.Page<>(customers.find(sort, offset, limit), customers.count()))
            .onRowSave((rowId, v) -> saveRow(s, rowId, v));
    table.table().setTitle("Customers (" + table.total() + ")");
    table.table()
            .action(on(UiAction.primary("new", "New customer"))
                    .click(e -> s.editor = CustomerForm.State.forNewCustomer()))
            .rowAction(onRow(UiAction.secondary("all-fields", "All fields")).click(e ->
                    customers.byId(UUID.fromString(e.rowId()))
                            .ifPresent(c -> s.editor = CustomerForm.State.forCustomer(c))))
            .rowAction(onRow(UiAction.danger("delete", "Delete").confirm("Delete this customer?")).click(e -> {
                customers.delete(UUID.fromString(e.rowId()));
                toast(UiToast.success("Customer deleted."));
            }));
    return table.node();
}
```

What you get without writing it:

- **Sorting.** A click on a sortable header sets the sort in `s.table`, goes
  back to page 1, and shows the marker. The source gets a `TableSort`
  (`sort.column()` is the column's name, `sort.descending()`), or `null`
  while unsorted. In SQL, map the column name to an `ORDER BY` you allow.
- **Paging.** With more than five customers, the pagination footer appears,
  bound to `s.table`. Call `.loadMore()` on the binding instead, and a
  *Load more* button adds the next five rows, with a patch that only
  appends them.
- **Row actions.** `onRow(action).click(...)` binds one listener for all
  rows. `e.rowId()` says which row. *All fields* opens the step 5 dialog
  for that customer, so the component now serves "new" and "edit".
- **Editing in the row.** The editable columns add an *Edit* button per
  row. It turns that row's editable cells into the fields, with *Save* and
  *Cancel*. Errors show in the cell with the input kept. A valid *Save*
  calls `onRowSave` with the row id and the typed values:

```java
private void saveRow(State s, String rowId, FormValues v) {
    UUID id = UUID.fromString(rowId);
    if (customers.emailTaken(v.get(EMAIL), id)) {
        s.table.rowForm().fieldError(EMAIL, "Another customer has this e-mail address.");
        return;
    }
    if (customers.byId(id).isEmpty()) {
        toast(UiToast.warn("This customer was deleted meanwhile."));
        return;
    }
    customers.save(new Customer(id, v.get(NAME), v.get(EMAIL), v.get(TIER), v.get(CREDIT_LIMIT)));
    toast(UiToast.success("Customer saved."));
}
```

A message put into `s.table.rowForm()` keeps the row in edit mode, just like
`fieldError` in the dialog. After a valid save, the answer is one `MERGE` of
that row.

:::warning Never put the rows into the state
The state holds the page, the sort and the row being edited, never the
customers. The source is asked again in every render, twice per event (see
step 1). It loads one page, so it stays cheap, and the table always shows
what the database says.
:::

Two things to know. **The form's rules apply in a row** through
`editWith(FORM)`: *Standard, limit 20000* is refused in the row as in the
dialog. A row has only its editable columns, so a rule that reads a field
the table does not edit is skipped there, and a message for the whole form
shows on the row's first editable cell. Also, editing in the row **needs
the SPA**, because a `<form>` cannot span a table row's cells. Without
JavaScript, sorting, paging and *Load more* work, but editing does not.

## 7. Tab state

"Tabs" means two things here, and both are state.

### a. Tabs inside the page

The core has a tab element: `UiSection` with one `UiSectionEntry` per tab
(see [Section](./elements/section.md)). The browser switches panels by itself,
with every panel in the page. To make the selected tab survive a reload,
keep it in the state, record it with a listener on each tab, and render
`initialSection` from it:

```java
UiSection tabs = UiSection.of("customer-tabs", null).initialSection(s.tab)
        .section(on(UiSectionEntry.of("tab-list", "Customers", customerTable(s)))
                .click(e -> s.tab = "tab-list"))
        .section(on(UiSectionEntry.of("tab-summary", "Summary", summary()))
                .click(e -> s.tab = "tab-summary"));
return UiStack.of("customers-page").child(tabs);
```

The panel switches at once in the browser. The click also tells the view,
and the answer is a single `MERGE` of `initialSection`. Because every panel is
rendered on every render, nothing in a hidden tab is lost by switching: the
table keeps its sort and page in `s.table` while *Summary* is shown, and an
input typed in a hidden panel is still there. `initialState` can read the
tab from the address, so `/customers?tab=tab-summary` opens on the summary:

```java
@Override
protected State initialState(RouteParams params) {
    State s = new State();
    s.tab = params.query("tab", "tab-list");
    return s;
}
```

`section(entry)` takes a ready-made entry — here one with a listener — in the
same chain as `section(id, title, content)`.

### b. Browser tabs

Each browser tab is its own instance of the view. `GET /customers` creates
one and lands on `/customers?_v=<id>`, and from then on the address names
that instance:

- **A reload keeps everything**: the tab, the sort, an open dialog with what
  was typed in it.
- **Two tabs never share state.** A second tab on `/customers` gets a new
  `_v`. An instance is bound to its owner, so the same address in another
  browser opens a fresh instance.
- **With the state in the client** (step 8), the address stays
  `/customers`, and a reload starts again from `initialState`.

A change made in one tab reaches the others through **push**. The view
declares what it shows in `render`:

```java
title("Customers");
subscribe(TOPIC);
```

and the application announces changes, here whenever the repository
saves or deletes (from step 1):

```java
customers.onChange(() -> views.publish(CustomersView.TOPIC));
```

`publish` tells every open page that subscribed to `"customers"` to fetch a
fresh render, over a stream the SPA opens by itself. The page then gets the
usual patch: a deleted customer is a `REMOVE` of its row, and the counts in
*Summary* change with a `MERGE`. With the state on the server, what a user is
typing in another field survives the refresh. See [Push](./stateful-views.md#push)
for the details and limits.

## 8. Where the state lives

The view class does not change. One setting on the endpoint decides:

```java
return new SuiViewEndpoint(SuiViewSettings.defaults()
                .withStateLocation(SuiViewSettings.StateLocation.CLIENT)
                .withClientStateKey(key),                 // ≥ 32 random bytes, the same on every node
        new InMemoryViewStateStore(), new ObjectMapper())
        .register(() -> new CustomersView(customers));
```

| | `SERVER` (default) | `CLIENT` |
|---|---|---|
| Kept in | a `ViewStateStore` on the server; the browser holds the id | a signed packet the browser sends back with every event |
| Reload | keeps the state | starts from `initialState` |
| Without JavaScript | works | does not |
| Cluster | needs a shared store | needs only the same key on every node |
| Push refresh | a patch; typed input survives | the whole page; unsent input is lost |
| Size | no cap | 4096 bytes encoded, more is an error |

Pick `CLIENT` for small states and many users. Stay on `SERVER` when a reload
must keep the page, when pages get pushed to while people type, or when
no-JS browsers matter. This page's state is a tab name, a `TableState` and,
while the dialog is open, a form, so its packet is a few hundred bytes.

:::danger Nothing secret in the state
The client packet is signed, not encrypted. The user can read every field
of the state (but not change it). Keep ids and choices there, never
passwords, tokens or data the user must not see.
:::

More in [Where the state lives](./stateful-views.md#where-the-state-lives).

## 9. Two-way binding

So far the form reads the object and `submit` hands back values. The binding
can also write them into the object. Give each field a setter next to its
getter, here on a JavaBean:

```java
public class CustomerBean {

    private String name;
    private String email;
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

The bean can live in the state, next to its `FormState`. Pass it to `form`,
and the fields show the bean — except after a failed check, when they show
what was typed and the messages:

```java
public static class State {
    CustomerBean customer = new CustomerBean();
    FormState form = new FormState();
}
```

```java
return UiStack.of("customer-page")
        .child(UiText.of("summary", s.customer.getName() + " · " + s.customer.getEmail()))
        .child(form("customer", FORM, s.form, s.customer)
                .action(on(UiAction.primary("save", "Save")).click(e -> {
                    if (FORM.writeBeanIfValid(e, s.form, s.customer)) {
                        toast(UiToast.success("Customer saved."));
                    }
                })));
```

- **`writeBeanIfValid`** checks every field and every rule first and writes
  only when all pass. On a failure the bean is untouched and `s.form` has
  the messages. `writeBean(values, bean)` writes values you already have.
- **`validateOnChange()`** checks a field as the user leaves it (in the SPA).
  The browser sends that one field; a valid value goes straight into the
  bean, so the summary above follows, and the answer patches that field and
  the summary only. Rules across fields wait for *Save*.
- A field without a setter is read-only: it is shown, never written.

A record has no setters. `FormBinding.ofRecord(Customer.class, …)` — the
binding `CustomerFields.FORM` has been one since step 3 — builds a new record
from the values, taking the components without a field from the existing
one:

```java
return form("customer", FORM, s.form)
        .action(on(UiAction.primary("save", "Save")).click(e ->
                FORM.writeRecordIfValid(e, s.form, customer).ifPresent(changed -> {
                    customers.save(changed);
                    toast(UiToast.success("Customer saved."));
                })));
```

`ofRecord` checks the fields against the record's components when the
binding is declared: a field of the wrong type, or one that can be left
empty for an `int`, fails at startup, not on the first save.

## 10. Bean Validation

If the rules already sit on the class as Jakarta Bean Validation
annotations, the form can use them. They live in a module of their own, so
the stateful module stays free of the API:

```xml
<dependency>
    <groupId>ai.mindconnect</groupId>
    <artifactId>mc-semantic-ui-stateful-validation</artifactId>
</dependency>
<!-- plus a provider, e.g. org.hibernate.validator:hibernate-validator -->
```

Annotate the customer:

```java
public record Customer(UUID id,
                       @NotBlank @Size(min = 2, max = 60) String name,
                       @NotBlank @Email String email,
                       @NotBlank String tier,
                       @Min(0) @Max(100000) BigDecimal creditLimit) {
}
```

and bind the form to the class. The fields carry no rules of their own:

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
        .bind(Customer.class, FormBinding.of(NAME, EMAIL, TIER, CREDIT_LIMIT));
```

The dialog of step 4 works unchanged with this `FORM`. What comes from the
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

`Customer.java`

```java
public record Customer(UUID id,
                       @NotBlank @Size(min = 2, max = 60) String name,
                       @NotBlank @Email String email,
                       @NotBlank String tier,
                       @Min(0) @Max(100000) BigDecimal creditLimit) {
}
```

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

`CustomerForm.java` is the class from [step 5](#5-turning-the-form-into-a-component), unchanged.

`CustomersView.java`

```java
@SuiRoute("/customers")
public class CustomersView extends SuiView<CustomersView.State> {

    /** What a change to the customers is published as. */
    static final String TOPIC = "customers";

    static final TableBinding<Customer> CUSTOMER_TABLE = TableBinding.of(c -> c.id().toString(),
                    TableColumn.editable(NAME).sortable(),
                    TableColumn.editable(EMAIL),
                    TableColumn.editable(TIER).sortable(),
                    TableColumn.editable(CREDIT_LIMIT).sortable())
            .editWith(FORM)
            .pageSize(5);

    public static class State {
        String tab = "tab-list";
        TableState table = new TableState();
        CustomerForm.State editor;     // null = dialog closed
    }

    private final CustomerRepository customers;

    public CustomersView(CustomerRepository customers) {
        this.customers = customers;
    }

    @Override
    protected State initialState(RouteParams params) {
        State s = new State();
        s.tab = params.query("tab", "tab-list");
        return s;
    }

    @Override
    protected UiNode render(State s) {
        title("Customers");
        subscribe(TOPIC);
        if (s.editor != null) dialog(editorDialog(s));

        UiSection tabs = UiSection.of("customer-tabs", null).initialSection(s.tab)
                .section(on(UiSectionEntry.of("tab-list", "Customers", customerTable(s)))
                        .click(e -> s.tab = "tab-list"))
                .section(on(UiSectionEntry.of("tab-summary", "Summary", summary()))
                        .click(e -> s.tab = "tab-summary"));
        return UiStack.of("customers-page").child(tabs);
    }

    private UiNode customerTable(State s) {
        BoundTable table = table("customers", CUSTOMER_TABLE, s.table, (offset, limit, sort) ->
                        new TableDataSource.Page<>(customers.find(sort, offset, limit), customers.count()))
                .onRowSave((rowId, v) -> saveRow(s, rowId, v));
        table.table().setTitle("Customers (" + table.total() + ")");
        table.table()
                .action(on(UiAction.primary("new", "New customer"))
                        .click(e -> s.editor = CustomerForm.State.forNewCustomer()))
                .rowAction(onRow(UiAction.secondary("all-fields", "All fields")).click(e ->
                        customers.byId(UUID.fromString(e.rowId()))
                                .ifPresent(c -> s.editor = CustomerForm.State.forCustomer(c))))
                .rowAction(onRow(UiAction.danger("delete", "Delete").confirm("Delete this customer?")).click(e -> {
                    customers.delete(UUID.fromString(e.rowId()));
                    toast(UiToast.success("Customer deleted."));
                }));
        return table.node();
    }

    private void saveRow(State s, String rowId, FormValues v) {
        UUID id = UUID.fromString(rowId);
        if (customers.emailTaken(v.get(EMAIL), id)) {
            s.table.rowForm().fieldError(EMAIL, "Another customer has this e-mail address.");
            return;
        }
        if (customers.byId(id).isEmpty()) {
            toast(UiToast.warn("This customer was deleted meanwhile."));
            return;
        }
        customers.save(new Customer(id, v.get(NAME), v.get(EMAIL), v.get(TIER), v.get(CREDIT_LIMIT)));
        toast(UiToast.success("Customer saved."));
    }

    private UiNode summary() {
        long premium = customers.all().stream().filter(c -> c.tier().equals("premium")).count();
        return UiStack.of("summary")
                .child(UiText.of("summary-total", customers.count() + " customers"))
                .child(UiText.of("summary-premium", premium + " of them premium"));
    }

    private UiDialog editorDialog(State s) {
        UiNode form = child("editor", s.editor, new CustomerForm(customers)
                .onSaved(() -> s.editor = null)
                .onCancelled(() -> s.editor = null));
        return on(UiDialog.withId("customer-dialog", s.editor.isNew() ? "New customer" : "Edit customer", form))
                .close(e -> s.editor = null);
    }
}
```

`CustomersApp.java`

```java
public final class CustomersApp {

    public static void main(String[] args) throws Exception {
        var customers = new CustomerRepository();
        var views = new SuiViewEndpoint()
                .register(() -> new CustomersView(customers));
        customers.onChange(() -> views.publish(CustomersView.TOPIC));

        var router = new UiRouter().add(views);
        try (var server = UiHttpServer.on(router)
                .port(9193)
                .html(new SuiHtmlDocument(new SuiServerRenderer())::render)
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
`ai.mindconnect.ui.stateful`, `ai.mindconnect.ui.endpoint` (`UiRouter`,
`UiEndpoints`), `ai.mindconnect.ui.endpoint.jdk` (`UiHttpServer`) and
`ai.mindconnect.ui.ssr`, plus `java.math`, `java.util`,
`jakarta.validation.constraints` and static imports of `CustomerFields`.

### What you did not write

- No controller and no endpoint per button. Every listener is a lambda next
  to its node.
- No patch. Each answer is the difference between two renders, computed
  for you.
- No hidden fields, session attributes or request-parameter parsing.
  Form input, messages, sort, page, the row being edited, the open dialog
  and the selected tab are all fields of `State`.
- No validation plumbing. The same `FormField`s and rules check the dialog
  and the row, and keep what the user typed.
- No refresh logic. Another tab's change arrives by `subscribe`/`publish`.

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
- **The shipped store is in memory.** Instances are lost on restart, and a
  persistent store (JDBC) is not there yet. Idle instances are dropped after
  30 minutes; an event on a dropped one reopens the route and says so in a
  toast.
- **The JavaFX client** does not apply patches to list items or table rows
  yet.
- **Bean Validation without Expression Language**: the default messages of
  `@DecimalMin`/`@DecimalMax` contain an expression and come out raw with
  `ParameterMessageInterpolator`; use `@Min`/`@Max` or a message of your
  own. `@Size(max)` is checked on the server only (a field has no
  `maxLength` in the browser), and class-level constraints run on the
  write paths (`writeBeanIfValid`, `writeRecordIfValid`), not on `submit`.
