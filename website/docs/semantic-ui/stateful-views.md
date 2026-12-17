---
title: Stateful views
sidebar_position: 12
---

# Stateful views (server-side state, Vaadin-style)

:::warning Experimental

Stateful views are new and experimental. The API, the wire format and the
stored view state may change in any release, without a migration path. Try
them, and expect to adapt your code when you upgrade.

:::

Everything else in semantic-ui is stateless: a controller returns a `UiPage`
or a `UiPatch`, and the next request starts from nothing. **Stateful views**
add a second way to program the same UI, in the add-on module
`mc-semantic-ui-stateful`:

- you write a **view class** with a **model** — a plain object holding what
  the page shows — and a `render` method that builds the tree from it with
  the usual builders;
- you attach **Java listeners** to nodes — `on(button).click(e -> …)` — no
  controller endpoint per action;
- the framework keeps the model between requests, renders again after every
  event and sends **only the difference** as a `UiPatch`.

The browser client, the SSR renderer and the JavaFX client need nothing new:
a listener is an ordinary trigger to one generic endpoint, and the answer is
an ordinary patch. A view even works without JavaScript.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful</artifactId>
  <version>0.7.0</version>
</dependency>
```

The stateful modules are first published with the release that follows
0.6.0; no earlier version has them. Beside this module an application needs
a host — `mc-semantic-ui-endpoint-jdk` or `mc-semantic-ui-endpoint-spring` —
and Handlebars to render the page as HTML. The
[tutorial](./stateful-tutorial.md) starts from an empty project on the JDK
server, [With Spring Boot](#with-spring-boot) lists what a Spring application
adds, and [the demos](#the-demos) run both.

## A view

```java
@SuiRoute("/products")
public class ProductsPage extends SuiView<ProductsPage.Model> {

    public static final Topic PRODUCTS = Topic.of("products");   // what a change to the products is published as

    static final TableBinding<Product> PRODUCT_TABLE = TableBinding.of(product -> product.id().toString(),
            TableColumn.of("sku", "SKU", Product::sku).sortable(),
            TableColumn.editable(ProductEditComponent.NAME).sortable(),     // a FormField: edited in the row
            TableColumn.editable(ProductEditComponent.PRICE).sortable())
        .pageSize(8).loadMore();                                     // leave loadMore() out for pages

    /** What the page shows. Stored between requests; a plain JSON-able class. */
    public static class Model {
        String query = "";
        TableState table = new TableState();
        TablePage<Product> products;
    }

    private final ProductRepository products;  // from the factory, never stored

    public ProductsPage(ProductRepository products) {
        this.products = products;
    }

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.query = params.query("q", "");
        reload(model);
        return model;
    }

    private void reload(Model model) {
        model.products = PRODUCT_TABLE.load(model.table, (offset, limit, sort) ->
                new TablePage<>(products.find(model.query, sort, offset, limit), products.count(model.query)));
    }

    @Override
    protected UiNode render(Model model) {
        on(PRODUCTS, () -> reload(model));     // published anywhere; also runs when the page is shown again
        var editor = new ProductEditComponent(products);
        on(editor.saved, product -> {
            products.save(product.id() == null ? product.withId(UUID.randomUUID()) : product);
            toast(UiToast.success("Saved."));
            closeDialog(editor);
            reload(model);
        });
        on(editor.cancelled, product -> closeDialog(editor));
        UiForm search = UiForm.of("search", null)
                .field(UiField.text("q", "Search", model.query).asEditable())
                .action(on(UiAction.primary("Search")).click(e -> {
                    model.query = e.value("q", "");                 // the form travels with the event
                    model.table.page(1).stopEditing();
                    reload(model);
                }));
        return UiStack.of(
                search,
                table(PRODUCT_TABLE, model.table, model.products, () -> reload(model),
                        (row, values) -> products.byId(UUID.fromString(row.id())).ifPresent(product ->
                                products.save(ProductEditComponent.PRODUCT_FORM.writeRecord(values, product))))
                        .title("Products (" + model.products.total() + ")")
                        .action(on(UiAction.primary("New product")).click(e ->
                                openDialog(editor, new Product(null, "", "", BigDecimal.ZERO))))
                        .rowAction(onRow(UiAction.secondary("Edit")).click(e ->
                                products.byId(UUID.fromString(e.rowId())).ifPresent(product -> openDialog(editor, product))))
                        .rowAction(onRow(UiAction.danger("Delete").confirm("Delete this product?")).click(e -> {
                            products.delete(UUID.fromString(e.rowId()));
                            toast(UiToast.success("Deleted."));
                            reload(model);
                        })),
                dialog(product -> product.id() == null ? "New product" : "Edit product", editor)); // declared here; opened above
    }
}
```

`ProductEditComponent` is the form in the dialog, a [component](#components) with
two events. `render` declares everything that reacts — the topic, the
component and its events, the buttons, the dialog —; the listeners only
change the model and open or close the dialog.

Views are registered with a factory — nothing is scanned — on a
`SuiViewEndpoint`, which mounts on the endpoint framework like any other
endpoints, so the same views run on Spring and on the JDK's own server:

```java
var views = new SuiViewEndpoint()                       // defaults, in-memory store
        .register(CounterPage::new)                      // path from @SuiRoute
        .register(() -> new ProductsPage(products));     // collaborators through the constructor
var router = new UiRouter().add(views);               // JDK: UiHttpServer.on(router).start()
```

On Spring Boot the endpoint is a bean and no router is built by hand, see
[With Spring Boot](#with-spring-boot).

`GET /products` opens an instance and lands on `/products?_v=<id>`. From
then on every listener posts to `/sui/s/<id>/<node>/<event>` and gets back the
patch that brings the page up to date — a click on *Search* is one `MERGE`
per changed text plus the table's changed rows. A page can live at `/` as
well, `@SuiRoute("/")`: it lands on `/?_v=<id>`, and its events and stream
stay under `/sui/s/…`.

## The model

**The model holds what the page shows.** Not only the query and the page
number, but the application's own objects: the page of products in the
table. `initialModel` loads what the page shows first; a listener that
changes what the page shows loads that too — the search above sets the query
and calls `reload`. `render` reads the model, not the repository; it only
hands collaborators on to listeners and components. Collaborators come
through the constructor and are never stored; the factory makes a view per
request.

**What is stored** is the model, the input of forms that did not reach their
object yet, and the open dialogs with the models they show:
`{"model":…,"forms":…,"dialogs":{"product-edit":{…}}}`. The product being edited
is not a field of `Model`: `openDialog(editor, product)` hands it to the
dialog, which keeps it until it is closed.

**The model is stored as JSON** — its fields, whatever their visibility, by
Jackson — as the instance's view state, between requests. That is what makes
the mode cluster-capable: any node can load it, render, and apply the event.
Listeners never have to survive between requests: `render` binds them anew
every time, and they are ordinary lambdas. Records, beans, lists and maps of
them are fine; a `BigDecimal` keeps its scale.

**Topics** say what the rest of the application changes:
`on(PRODUCTS, () -> reload(model))` in `render` runs when anybody calls
`views.publish(ProductsPage.PRODUCTS)` while the page is open (see
[Push](#push)), and when the page is shown again — a reload, the back
button —, since it may have missed a publish meanwhile. Data no topic covers
is as old as the last listener that loaded it.

**Listeners change the model and return nothing.** Toasts, navigation and
dialogs are not return values: `toast(...)` and `navigate(...)` are intents
recorded for this one response, and `openDialog(...)` / `closeDialog(...)`
open and close a dialog that `render` declared (see [Dialogs](#dialogs)).

**The diff runs on the JSON.** After the listener, the new tree is compared
with the one the client has: the one it last received, with what the user
typed into the fields the listener read — so a form the listener cleared is
cleared on the screen, and input nobody read is left alone. Property by
property: a changed attribute is a `MERGE` naming just that attribute, a
child appended to a stack or a row appended to a table is an `APPEND`, a
removed child a `REMOVE`, anything structural a `REPLACE` of the parent.
Because it looks at the JSON shape, it works for every node type —
extensions included — with no per-type code. If the patch would be bigger
than 60 % of the page, the page is sent.

**One instance per tab.** The instance id travels in the URL (`?_v=…`). A
reload keeps the model; the back button lands on the instance the URL names;
two tabs on the same route are two instances. Idle instances are dropped
after 30 minutes (configurable); an event on a gone instance reopens the
route and says so in a toast.

### What an event does

1. Load the stored model.
2. `beforeRender(model)`, then render #1 — it finds the listener; with the
   state in the client it is also the page the client shows.
3. Run the listener — for a push, the listeners of the topic that was published.
4. `beforeRender(model)`, then render #2.
5. Diff the two trees, store the model, answer with the patch.

### Data the model does not store

A field marked `transient` is not stored. Fill it in `beforeRender`, which
runs before every render:

```java
public static class Model {
    String query = "";
    TableState table = new TableState();
    transient TablePage<Product> products;     // not stored: read before every render
}

@Override
protected void beforeRender(Model model) {
    model.products = LIST.load(model.table, (offset, limit, sort) ->
            new TablePage<>(products.find(model.query, sort, offset, limit), products.count(model.query)));
}

@Override
protected UiNode render(Model model) {
    return table(LIST, model.table, model.products);
}
```

A page in this style that should be pushed to still listens to the topic in
`render`, with nothing to load — `on(topic)` without a listener means
"render again when this is published":

```java
on(ProductsPage.PRODUCTS);                 // pushed to; nothing to load, beforeRender reads
```

No listener has to load anything, and the stored model
stays small. The price is the data source, asked twice per event because an
event renders twice:

| Rows | Open | Click elsewhere | Sort | Push |
|---|---|---|---|---|
| stored in the model, loaded by the listeners | 1 | 0 | 1 | 1 |
| `transient`, read in `beforeRender` | 1 | 2 | 2 | 2 |

The counts are the same in both [state locations](#where-the-state-lives).
Keep the data in the model unless it is too big to store or must be read
fresh on every render.

What is stored, typically: a counter is 310 B as a client packet, the
supplier form 361 B; a table page of 8 stored rows next to a click counter is
378 characters of JSON on the server and 457 as a packet; the demo's product
page is 808 B with 8 rows (848 B while its dialog shows a new product) and
about 1.6 kB with all 25 loaded.

## Ids

A listener needs an id to post to, and the diff matches nodes by id. Almost
none have to be written:

- **Bound nodes** without an id get one from their label and kind: `+1` →
  `plus-1-action`, *New product* → `new-product-action`, *Save* →
  `save-action`. A second one with the same label in the same part gets
  `-2`, `-3`.
- **Forms and tables** are named after where their object sits in the
  model: `form(SUPPLIER_FORM, model.supplier)` is `supplier`, a table over
  `model.table` is `table`. When the object is the part's whole model, they
  are `form` and `table`.
- **Everything else** without an id is named after its place:
  `<parent id>~<n>`, counting only the siblings without an id, under the root
  `sui-root`. The counter's text is `sui-root~0`.
- **Data ids** — rows, columns, list items, tree nodes — are the ones you
  give them, page-wide: two tables showing the same items need different
  row ids.
- **In a component** every id gets the component's prefix: its part's path
  in the parent's model (`apples.plus-1-action`, `baskets.0.plus-1-action`),
  or in a dialog the dialog's name (`product-edit.form`, `product-edit.create-action`).
  The component's root, without an id, is the prefix itself (`apples`). Data
  ids keep theirs.
- **Dialogs** are named after their component's class, never after the
  title: `ProductEditComponent` is `product-edit-dialog`,
  `CustomerEditComponent` `customer-edit-dialog`; a plain dialog without a
  component after its title, *Notice* `notice-dialog`. The ids are the same
  whether the dialog is open or closed.

An id you set yourself is kept (prefixed in a component). Two nodes with the
same id fail the render with a message naming it. Ids derived from labels and
places stay the same across renders; a label that changes changes the id,
which costs a `REPLACE` of that node.

## Binding events

| Call | Meaning |
|---|---|
| `on(node).click(h)` | Also `.dblClick`, `.change`, `.input`, `.hover`, `.leave`. Returns the node, so it chains into the builders. |
| `onRow(action).click(h)` | Table row action; `e.rowId()` is the row. |
| `on(dialog(...)).close(h)` | The user closed the dialog — ×, backdrop, Escape. Optional: the dialog closes by itself, `h` runs first. |
| `on(component.event, value -> …)` | What a component tells its parent, see [Components](#components). In `render`, where the component is created. |
| `on(topic, () -> …)` | Something the rest of the application changed, see [Push](#push). In `render`. |
| `on(table).page(h)` | Pagination of a hand-built `UiTable`; `e.intValue("page", 1)` is the target page. Call `table.paginate(...)` first. |
| `on(table).sort(h)` | Sortable headers of a hand-built table; `e.sortColumn()` and `e.sortDirection()` are what the header asks for. |
| `on(upload).upload(h)` | `UiUpload` drop zone or `FILE` field; `e.attachments()` has the files. |
| `on(drawer).close(h)` / `.stateChange(h)` | `UiDrawer`; `e.value("state")` is `OPEN`, `MINIMIZED` or `CLOSED`. `on(group).activeChange(h)` for a `UiDrawerGroup`, `e.value("drawer")` is the drawer in front. |
| `on(node).payload("other-form").click(h)` | Send another node's form values instead of the enclosing form's. |

`UiEvent` gives you the node, the event, the row, the harvested form
(`value`, `intValue`, `boolValue`, `values`), the attachments and the
principal; `e.child("address")` is the event as the component mounted at
`address` sees it, so a parent can read a child's form.

## Components

A private method of the view is enough for a part of one page. A part with
listeners of its own, used in several views or several times on one page, is
a `SuiComponent<M>` — the same `render(model)`, `beforeRender`, `on`,
`onRow`, `form`, `table`, `dialog`, `toast`, `navigate` and `context()` as a
view, over a part of the page's model:

```java
public class Counter extends SuiComponent<Counter.Model> {

    public static class Model {
        String label;
        int count;
        Model() { }
        Model(String label) { this.label = label; }
    }

    @Override protected UiNode render(Model model) {
        return UiStack.of(
                UiText.of(model.label + ": " + model.count),
                on(UiAction.secondary("+1")).click(e -> model.count++));
    }
}
```

```java
public static class Model {
    Counter.Model apples = new Counter.Model("Apples");
    Counter.Model pears = new Counter.Model("Pears");
    List<Counter.Model> baskets = new ArrayList<>(List.of(new Counter.Model("Basket")));
}

@Override protected UiNode render(Model model) {
    var counter = new Counter();                 // created where it is used, mounted three times
    UiStack page = UiStack.of(
            counter.of(model.apples),            // ids apples.plus-1-action, …
            counter.of(model.pears));            // ids pears.plus-1-action, …
    model.baskets.forEach(basket -> page.child(counter.of(basket)));   // baskets.0.plus-1-action
    return page;
}
```

- **The component is created in `render`**, where it is used, and is
  never a field: its constructor takes collaborators only, and it holds no
  state of its own. One object can be mounted any number of times. **Its
  model is a part of the page's model**, so the page stays one JSON tree:
  the parent creates the part, and drops it to remove the component —
  `of(null)` renders nothing.
- **The prefix is the part's path** in the parent's model — field names,
  list indexes, map keys, joined with `.` — found by identity. Where the
  same object sits at two places, the shorter path wins (`selected`, not
  `rows.3`); two equally short ones are an error. Nested components chain:
  `customer.address`. In a dialog the prefix is the dialog's name instead.
- **`of("name", part)`** names the mount yourself — segments of letters,
  digits, `-` and `_`, joined with `.`. It is needed where no path can be
  found: a `String`, number, enum or date as the part, an object that is not
  in the model, or the parent's whole model. The error says so.

**Upwards**, a component declares events and fires them from its listeners;
the parent listens in `render`, next to where it creates the component:

```java
final Event<Product> saved = event();
final Event<Product> cancelled = event();
// …
.action(on(UiAction.secondary("Cancel")).click(e -> cancelled.fire(product)));
```

```java
var editor = new ProductEditComponent(products);
on(editor.saved, product -> {
    products.save(product.id() == null ? product.withId(UUID.randomUUID()) : product);
    toast(UiToast.success("Saved."));
    closeDialog(editor);
    reload(model);
});
on(editor.cancelled, product -> closeDialog(editor));
```

The parent's listener gets the value; it sees the parent's model because it
is a lambda in the parent's `render`, and it runs as the mount that
registered it — when the parent is itself a component mounted twice, the
one whose child fired. What it changes shows in the same patch. `fire` works
only in a listener of the component that declares the event; in `render` or
anywhere else it throws.

**A component in a dialog** is the usual case: `dialog("Product", editor)`,
opened with `openDialog(editor, product)`, see [Dialogs](#dialogs). Each wire, step by step with a running example, is in
[Components: wiring parent and child](./stateful-components.md).

## Dialogs

A dialog is declared in `render` and opened by a listener. `render` says
which dialogs the page has; a call says which one is open:

| Call | Where | Meaning |
|---|---|---|
| `dialog(title, component)` | `render` | Declares a dialog showing a component. Returns the `UiDialog` to place in the tree; shows nothing until opened. |
| `dialog(model -> title, component)` | `render` | The same with a title made from the model it was opened with — *New product* or *Edit product*. |
| `dialog(name, title, component)` | `render` | Either of the above under a name of your choice — for two dialogs showing one component class. |
| `dialog(title, content)` | `render` | A dialog with plain content, a notice or a confirmation. |
| `openDialog(component, model)` | listener | Opens the component's dialog with `model` as the component's model. |
| `openDialog(dialog)` | listener | Opens a plain dialog. |
| `closeDialog(component)` / `closeDialog(dialog)` | listener | Closes it; nothing happens when it is closed already. |
| `closeDialog()` | listener | Closes the dialog the clicked control sits in — a *Cancel* or *OK* inside it. |
| `on(dialog(...)).close(h)` | `render` | Runs `h` when the user closes it — ×, backdrop, Escape. |

The products page above is the usual case: `dialog(product -> …, editor)` in
`render`, `openDialog(editor, product)` in *New product* and *Edit*,
`closeDialog(editor)` in the editor's `saved` and `cancelled`. A plain
dialog needs no component; if its content needs a value, use one:

```java
UiDialog notice = dialog("Notice", UiStack.of(
        UiText.of("Prices change on Monday."),
        on(UiAction.primary("OK")).click(e -> closeDialog())));   // closes the dialog it sits in
return UiStack.of(
        UiText.of("Seen " + model.seen + " times"),
        on(UiAction.secondary("Show notice")).click(e -> openDialog(notice)),
        on(notice).close(e -> model.seen++));
```

- **The user closes a dialog by themselves.** The ×, a click on the
  backdrop and Escape close it with or without a close listener, and with
  or without JavaScript. The listener runs first, in the same event;
  `closeDialog(...)` from a listener does not run it.
- **Render declares, listeners act.** `openDialog` of a dialog the page's
  last render did not declare fails at once, naming it. A dialog a later
  render no longer declares is closed. Opening an open dialog shows the new
  model; closing a closed one changes nothing, and a late × on it answers
  with an empty patch.
- **Ids** come from the name, which comes from the component's class —
  `ProductEditComponent` without its `Component`: `product-edit-dialog`, the
  component in it `product-edit.form`, `product-edit.sku`,
  `product-edit.create-action`. The title plays no part, so it may change
  while the dialog is open — the client gets a merge of the new title. They
  are the same whether the dialog is open or closed. A dialog declared
  inside a component gets that component's prefix.
- **What is stored**: the open dialogs, by name, with the component's model,
  next to the page's model — `"dialogs":{"product-edit":{"id":null,"sku":"",…}}`;
  a plain dialog stores `null`. The model is read back as the component's
  `M`. A reload shows an open dialog again with its model and what was
  typed into it. On the products page the dialog adds about 40 bytes to the
  client packet.

## Forms

A `FormBinding` declares a form's fields once — name, label, kind, how to read
the value from an object, rules — and does the rest: the fields showing the
object, reading and converting a submit, checking it, and keeping what the
user typed until it is valid.

```java
static final FormField<Product, String> SKU = FormField.text("sku", "SKU", Product::sku).required();
static final FormField<Product, String> NAME = FormField.text("name", "Name", Product::name).required();
static final FormField<Product, BigDecimal> PRICE = FormField.decimal("price", "Price", Product::price)
        .required().min(BigDecimal.ZERO, "Price must be ≥ 0.");
static final FormBinding<Product> PRODUCT_FORM = FormBinding.ofRecord(Product.class, SKU, NAME, PRICE);

@Override
protected UiNode render(Product product) {
    return form(PRODUCT_FORM, product)
            .action(on(UiAction.primary(product.id() == null ? "Create" : "Save")).click(e ->
                    PRODUCT_FORM.writeRecordIfValid(e, product).ifPresent(changed -> {
                        if (products.skuTaken(changed)) PRODUCT_FORM.fieldError(e, SKU, "Already taken.");
                        else saved.fire(changed);
                    })))
            .action(on(UiAction.secondary("Cancel")).click(e -> cancelled.fire(product)));
}
```

`form(binding, object)` shows an object of the model; its id is the object's
path (see [Ids](#ids)), `form(id, binding, object)` sets one yourself.
**Input that is not valid yet is kept by the framework**, not in your model:
`abc` in a number field comes back as typed with *Enter a number.* beneath
it, until a valid submit, or until something else changes the object the
form shows — then the form shows the object again. `writeRecordIfValid`
returns the changed copy only when every field and every cross-field rule
(`PRODUCT_FORM.check(...)`) passes; assign it where the record was, or fire
it. A message only the application can know goes in afterwards:
`fieldError(e, FIELD, message)` or `formError(e, message)` — the form then
shows the input as sent again.

For values that go somewhere else than into the object, `submit(e)` hands
them out:

```java
.action(on(UiAction.primary("Send")).click(e -> MESSAGE_FORM.submit(e).ifPresent(values -> {
    mail.accept(values.get(EMAIL), values.get(TEXT));
    model.sent = true;
})));
```

Kinds are text, textarea, password, richtext, hidden, integer, decimal,
currency, percent, bool, date, time, dateTime, select and multiselect, read
in the browser's own format; rules are `required`, `min`/`max`,
`minLength`/`maxLength`, `pattern` and `check(predicate, message)`. Inside
a component the ids are prefixed like any other, so the same form can sit on
a page twice.

## Two-way binding

To have the binding write into a bean, as Vaadin's `Binder` does, give every
field a setter after its getter — each kind has that overload — and keep the
bean in the model:

```java
static final FormField<Supplier, String> NAME =
        FormField.text("name", "Name", Supplier::getName, Supplier::setName).required();
static final FormField<Supplier, Integer> LEAD_DAYS =
        FormField.integer("leadDays", "Lead time", Supplier::getLeadDays, Supplier::setLeadDays).min(1);
static final FormBinding<Supplier> SUPPLIER_FORM = FormBinding.of(NAME, LEAD_DAYS);

public static class Model {
    Supplier supplier = new Supplier();     // a plain bean, stored with the model
}

@Override protected UiNode render(Model model) {
    return form(SUPPLIER_FORM, model.supplier)
            .action(on(UiAction.primary("Save")).click(e -> {
                // writes only if every check passed; on any message the bean is untouched
                if (SUPPLIER_FORM.writeBeanIfValid(e, model.supplier)) suppliers.accept(model.supplier);
            }));
}
```

The fields show the bean — a change a listener makes to it shows too —,
except while input is kept: then they show it as typed, so nothing is lost.
Invalid input never reaches the bean. `writeBean(values, bean)` writes
without asking; `hasChanges(e, bean)` says whether the input means other
values than the bean holds. A field without a setter is read-only for the
bean.

**Records.** Declare the binding with the record's class, as `PRODUCT_FORM`
above; fields are matched to components by name and checked when the binding
is declared — a name that matches no component, a `BigDecimal` for a
`long`, a field that can be empty for a primitive (mark it `required()`)
fail at once. `writeRecordIfValid(e, existing)` builds a copy with the
changes; components without a field are copied from `existing`, without one
(`null`) they are `null`, `0` or `false`.

**Validate on change.** `FormBinding.of(...).validateOnChange()` gives every
field a change listener whose payload is that field alone: leaving a field
sends one small request, the field's message appears or goes, and a valid
value is written into the bean (a record cannot be written to, so its form
keeps the input). Only that field (and what renders from the bean) is
patched; what the user typed in other fields and has not sent stays as it
is. Rules across fields wait for the submit. Needs the SPA; off by default.

**In a row.** A table's row save hands over the `EditedRow` and the row's
values; `writeBeanIfValid(values, row, bean)` writes them into the row's
bean (only the editable columns), `writeRecordIfValid(values, row, existing)`
builds the changed record — a validator's messages land on the row.

## Bean Validation

The add-on `mc-semantic-ui-stateful-validation` checks forms and editable
rows with the Bean Validation constraints of the bound class, like Vaadin's
`BeanValidationBinder`. It brings `jakarta.validation-api` only; add a
provider.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful-validation</artifactId>
  <version>0.7.0</version>
</dependency>
<dependency>
  <groupId>org.hibernate.validator</groupId>
  <artifactId>hibernate-validator</artifactId>
</dependency>
```

```java
static final FormBinding<Supplier> SUPPLIER_FORM = BeanValidation.of(VALIDATOR)
        .bind(Supplier.class, FormBinding.of(NAME, EMAIL, LEAD_DAYS, PREFERRED).validateOnChange());
```

- **Per field**: the constraints of the property named like the field, on
  the converted value (`Validator.validateValue`), also on a plain `submit`.
  An empty text field is checked as `null`, so `@Size`/`@Email` let it pass.
- **Whole object**: class-level and cross-property constraints on the
  written bean or built record, a violation on the field its path names,
  otherwise above the form; a bean is set back.
- **Derived**: `@NotNull`/`@NotEmpty`/`@NotBlank`/`@AssertTrue`/`@Size(min ≥ 1)` mark a
  field required, `@Min`/`@Max`/`@DecimalMin`/`@DecimalMax` set `min`/`max`.
- **Order**: conversion → the field's rules → property constraints → the
  binding's cross-field rules → object constraints; a field the form already
  calls "Required." gets no second message.
- **Limits**: messages in the validator's locale (the event carries no
  request locale); `@Size(max)` gives no `maxlength` (the core field has
  none); Hibernate Validator's default interpolator needs an EL
  implementation, or configure `ParameterMessageInterpolator`.

The hook underneath is `FormValidator<T>` in the stateful module — per
field, whole object, rendered field —, attached with `validateWith(...)` on
a `FormBinding` or `TableBinding`; any other validation library can plug in
there.

## Tables

A `TableBinding` declares a table once — columns with name, label, how to
read the cell and whether it sorts, and the row id. The model holds a small
`TableState` — page, sort, the row being edited — and the rows shown, a
`TablePage` (items and total) that `load` fills from a data source asked
only for the rows on screen:

```java
static final TableBinding<Product> PRODUCT_TABLE = TableBinding.of(product -> product.id().toString(),
        TableColumn.of("sku", "SKU", Product::sku).sortable(),
        TableColumn.editable(ProductEditComponent.NAME).sortable(),     // a FormField: edited in the row
        TableColumn.editable(ProductEditComponent.PRICE).sortable())
    .pageSize(8).loadMore();                                     // leave loadMore() out for pages

private void reload(Model model) {
    model.products = PRODUCT_TABLE.load(model.table, (offset, limit, sort) ->
            new TablePage<>(products.find(model.query, sort, offset, limit), products.count(model.query)));
}
// …
table(PRODUCT_TABLE, model.table, model.products, () -> reload(model),
        (row, values) -> products.byId(UUID.fromString(row.id())).ifPresent(product ->
                products.save(ProductEditComponent.PRODUCT_FORM.writeRecord(values, product))))
```

`table(...)` returns the `UiTable` — add a title, actions and row actions to
it. Its id is the `TableState`'s path in the model (`table`).

- **Sorting, pages, *Load more*** change the `TableState` and then call the
  `reload` you pass, which loads the rows anew. A sortable header sends its
  column and the next direction — the sorted one flips —; the table goes back
  to page 1 and shows the marker. The source gets a `TableSort` (`null`
  while unsorted). `load` also moves a page past the end back to the last
  one. With rows read in `beforeRender`, leave `reload` out:
  `table(LIST, model.table, model.products)`.
- **Pages or *Load more*.** With pages the pagination footer appears once
  there is more than one page. With `loadMore()` a button below the table
  (`table-more`, the two in a stack `table-block`) asks for one page more;
  the source is asked for everything loaded so far, and the patch appends
  only the new rows. Loading on scroll would need a scroll trigger in the
  core client, which it does not have yet.
- **Editing in the row.** An editable column names its `FormField`. *Edit*
  turns that row's editable cells into the fields; *Save* checks and converts
  like a `FormBinding` — errors under the field in the cell, input kept —
  and calls the row save handler with the `EditedRow` and the typed values.
  A message put on the row there (`row.fieldError("name", "Taken.")`,
  `row.formError(...)`) keeps it in edit mode; otherwise it leaves edit mode
  and `reload` runs. *Cancel* restores the row. One row at a time: editing
  another row, sorting or paging drops unsaved input. Entering and leaving
  edit mode is a `MERGE` of that row only. `editWith(FORM)` edits rows with
  the rules and validator of the form the fields are declared in —
  cross-field rules and Bean Validation included; a rule reading a field that
  is not an editable column is skipped in the row, and a message for the
  whole form shows on the row's first editable cell.
- **Limits.** Editing in a row needs the SPA — a `<form>` cannot span a table
  row's cells, so without JavaScript use a binding without editable columns;
  sorting, paging and *Load more* work without JavaScript.

## Without JavaScript

The SSR renderer turns the same trigger into a native `<form method="post">`.
The endpoint applies the event and answers `303 See Other` back to the
instance, whose `GET` renders the new model; toasts wait in the store for
that page. This needs the state on the server (see below). Nothing to
configure beyond what renders any page as HTML on your host. The
[stateful demo](https://github.com/mindconnect-ai/mc-semantic-ui/tree/main/demo/mc-sui-stateful-demo)
switches between the two with a cookie.

## Where the state lives

`SuiViewSettings.stateLocation` decides, for every view of an endpoint; the
view class does not change and does not know.

- **`SERVER`** (the default) — the instance lives in the `ViewStateStore`.
  The client holds only its id, in the address (`?_v=…`) and in every event
  URL; the answer names the version in `Sui-State-Version`, for logs and
  tests only — no client sends it back.
- **`CLIENT`** — the server keeps nothing. Every answer carries the whole
  instance as a signed packet in the `Sui-View-State` header, every page asks
  the SPA to send it back with its triggers (`UiPage.requestHeaders`), and
  the next event brings it along. Render #1 of the incoming model is the page
  the client is showing; if the data behind the view moved on since, the
  answer is the whole page instead of a patch. No store, no sweeping, no
  per-owner limit, no version conflicts.

```java
byte[] key = secrets.get();   // ≥ 32 random bytes, the same on every node, from your secrets
var views = new SuiViewEndpoint(SuiViewSettings.defaults()
                .withStateLocation(SuiViewSettings.StateLocation.CLIENT)
                .withClientStateKey(key),
        new InMemoryViewStateStore(), mapper)            // the store stays empty
        .register(CounterPage::new);
```

Pick `CLIENT` for small models and many users — nothing to store, nothing to
share between nodes. Stay on `SERVER` when the model is large, must not be
seen, must survive a reload, or no-JS browsers matter. The limits:

- **Size.** The packet is capped (`maxClientStateBytes`, 4096 encoded, to fit
  the 8 KB header limit of Tomcat with room for cookies); an open dialog's
  model counts too. A bigger model fails the call with a message naming the view, the size and the remedy:
  mark the model's fields with loaded data `transient` and fill them in
  [`beforeRender`](#data-the-model-does-not-store), keep fewer rows in it, or
  keep the state on the server. Typical sizes are listed there.
- **Nothing secret.** The packet is signed (HMAC-SHA256), not encrypted: the
  user can read the model, but not change it. It is bound to the owner, the
  route's view class and the idle timeout; anything else finds the page
  expired, the same answer the server mode gives.
- **Reload.** The address names the view, not an instance: a reload starts
  from `initialModel`, with the route's query parameters.
- **Push.** A push that changed something is answered with the whole page,
  see [Push](#push).
- **JavaScript.** It needs the browser SPA. A form post without JavaScript
  has no packet to send and lands on a fresh page; the JavaFX client does not
  send the packet either. Without a key the endpoint refuses to be built.

## Push

A change made elsewhere reaches the open pages that show it, without a click.
A `Topic` names the change, declared once and used by both sides: the page
listens in `render`, the application announces it.

```java
public static final Topic PRODUCTS = Topic.of("products");   // what a change to the products is published as

on(PRODUCTS, () -> reload(model));     // published anywhere; also runs when the page is shown again

products.onChange(() -> views.publish(ProductsPage.PRODUCTS));   // any thread; returns at once
```

`on(topic, listener)` both subscribes the page and says what to do — the same
verb as for an [event from a component](#components), but from anywhere. A
topic name is letters, digits and `_ . : -`, matched exactly; it carries no
data. A component listens the same way, `on(NOTES, () -> …)` in its
`render`, where its listener sees its part of the model; it runs only while
the component is mounted, once per mount. The page listens to the topics of itself and of
the components its last render mounted — a listener with nothing to do in
some state simply does nothing.

**Notify, then fetch.** `publish` renders nothing on its own. It tells every
listening page over one SSE stream per page (a `trigger` event naming the
topic, `POST <base>/{instance}/sui-topic/products`); the page fires it like a
click, and the normal path runs the topic's listeners — only those —,
renders, diffs and answers with the patch, an empty one when nothing on the
page changed. This works the same in both state locations (with the state in
the client the server has nothing to render from until the page sends its
packet), goes through the client's trigger queue so it cannot race a click,
and keeps the version check meaningful. It costs one round trip per push.
Per topic, publishes in a burst before the page fired it are one more
trigger; two topics published together are two.

**The stream** is named in the page's `activeStreams`, so the SPA opens it,
and follows on the server when a later render mounts components with other
topics; a page that listens to a topic for the first time is answered with
the whole page. It is served to the page's owner only and only for the topics
its last render listened to:
on the server by rendering the stored model when the stream is opened, in the
client through a token in its address signed with the packet's key. A
heartbeat every 20 seconds keeps it open and frees the connection of a page
that has gone. A stream lost to sleep or the network is opened again by the
next page the client applies (a navigation, a reload).

**What a push shows.** With the state on the server, the patch is diffed
against the page the client has: only what changed — a field, an open
dialog, a row being edited keep what the user typed unless the push changed
them (a change to one row of a table redraws that row alone). With the state
in the client, the packet holds only a hash of the page, so a push that
changed something is answered with the whole page: correct, but the screen is
drawn anew and unsent input is lost.

**Limits.** The shipped `InMemoryPushBus` reaches pages connected to this
node; a cluster passes a `PushBus` over something all nodes share. No push
without JavaScript, and no polling fallback.

A `PushBus` has two methods: `publish(topic)`, which must not wait for the
listeners, and `subscribe(listener)`, through which every node's engine hears
each topic published on any node. It is the third argument of the endpoint:

```java
var views = new SuiViewEndpoint(settings, store, new MyBrokerPushBus(broker), mapper);
```

To watch one message go through all of this, run the chat in the Spring demo
(`/chat`; its README follows one message step by step).

## Configuration and clustering

```java
return new SuiViewEndpoint(SuiViewSettings.defaults()      // /sui/s, _v, 30 min idle, 50 per owner, 0.6, sweep every minute
                .withIdleTimeout(Duration.ofMinutes(10)),
        new InMemoryViewStateStore(), mapper);
```

`ViewStateStore` is the SPI for where instances live. A shared store lets
every node of a cluster serve every event — no sticky sessions. The
store's version check catches a lost race; the event is applied once more
against the fresh model before the client is told to reload. Idle instances
are swept by the next call once the reap interval has passed; no thread is
started. Instances are bound to the principal (or a random token in the
session when anonymous) and invisible to anyone else.

A store of your own implements seven methods over `ViewInstance` — the id,
owner, version, last touch, the model as JSON and the last page sent:

| Method | What it does |
|---|---|
| `load(id)` | the instance, or empty |
| `insert(instance)` | stores a new one; an id that exists is an `IllegalStateException` |
| `update(instance, expectedVersion)` | replaces it if the stored version is still the expected one, else `VersionConflictException` — also for an id that is not stored |
| `touch(id, at)` | sets the last touch, nothing else |
| `delete(id)` | removes it; nothing happens for an unknown id |
| `expireIdle(idleBefore)` | removes what was last touched before that instant; returns how many |
| `trimOwner(owner, keep)` | keeps an owner's `keep` most recently touched instances; returns how many went |

A storage failure is a `StatefulException`, the base of every failure the
engine reports; the host maps each to a status.

### Stores

| Store | Survives a restart | Nodes | When |
|---|---|---|---|
| `InMemoryViewStateStore` (default) | no | one | development, tests, a single node where a restart may start pages over |
| `FileViewStateStore(Path)` | yes | one | a single node: one JSON file per instance in a directory |
| `PostgresViewStateStore(DataSource)` | yes | many | a cluster: one table shared by every node (module `mc-semantic-ui-stateful-postgres`) |

The PostgreSQL store is a module of its own; the JDBC driver and the
connection pool are the application's:

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful-postgres</artifactId>
  <version>0.7.0</version>
</dependency>
<dependency>
  <groupId>org.postgresql</groupId>
  <artifactId>postgresql</artifactId>
</dependency>
```

```java
var store = new PostgresViewStateStore(dataSource);   // the application's pool and driver
store.createSchema();                                 // idempotent; or the DDL in your migrations
var views = new SuiViewEndpoint(SuiViewSettings.defaults(), store, mapper);
```

The **file store** writes each instance to a temporary file and moves it into
place atomically, skips a file that does not parse with one warning, and
keeps owner, version and last touch in memory so the version check, the idle
sweep and the per-owner limit open no files. It is for one node: one store
per directory, no locking across processes.

The **PostgreSQL store** is plain JDBC on a `DataSource`: one table
(`sui_view_instance` unless named otherwise), created only by an explicit
`createSchema()` or your own migration. `update` is a single `UPDATE … WHERE
id = ? AND version = ?`, so of two nodes racing from one version one wins;
the idle sweep and the per-owner limit are one indexed `DELETE` each. Model
and page are `text` — nothing queries inside them. The DDL is in the module's
README.

**Sizing.** Every open tab is one instance, holding the last page it got next
to the model — a table view can be tens of kilobytes per tab. The idle
timeout and `maxInstancesPerOwner` bound the total; the usual idle sweep
cleans up with any store.

**Owners after a restart.** An anonymous owner is a token in the host's
session: for a page to survive a restart the session must survive it too, or
the user signs in and the principal is the owner.

## With Spring Boot

With `mc-semantic-ui-endpoint-spring` on the classpath, every `UiEndpoints`
bean is mounted on Spring MVC by itself — and `SuiViewEndpoint` is one. The
rest is ordinary Spring configuration. The dependencies:

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful</artifactId>
  <version>0.7.0</version>
</dependency>
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-endpoint-spring</artifactId>
  <version>0.7.0</version>
</dependency>
<dependency>
  <groupId>com.github.jknack</groupId>
  <artifactId>handlebars</artifactId>
  <version>4.3.1</version>
</dependency>
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-web</artifactId>
</dependency>
<!-- for Bean Validation on the forms: mc-semantic-ui-stateful-validation
     and spring-boot-starter-validation -->
```

The
[stateful Spring demo](https://github.com/mindconnect-ai/mc-semantic-ui/tree/main/demo/mc-sui-stateful-spring-demo)
has the wiring in one class, and a chat (`/chat`) that shows push at work.
This is that class without the beans of its start page and its chat:

```java
@Configuration
@EnableConfigurationProperties(StatefulViewConfiguration.ViewProperties.class)
public class StatefulViewConfiguration {

    @ConfigurationProperties("demo.views")
    public record ViewProperties(@DefaultValue("SERVER") StateLocation stateLocation,
                                 String clientStateKey,
                                 @DefaultValue("30m") Duration idleTimeout) {
    }

    @Bean
    SuiViewSettings suiViewSettings(ViewProperties properties) {
        var settings = SuiViewSettings.defaults()
                .withStateLocation(properties.stateLocation())
                .withIdleTimeout(properties.idleTimeout());
        if (properties.clientStateKey() != null && !properties.clientStateKey().isBlank()) {
            settings = settings.withClientStateKey(Base64.getDecoder().decode(properties.clientStateKey()));
        }
        return settings;
    }

    @Bean
    ViewStateStore viewStateStore() {
        return new InMemoryViewStateStore();
    }

    @Bean
    BeanValidation beanValidation(Validator validator) {
        return BeanValidation.of(validator);
    }

    @Bean
    SuiViewEndpoint suiViewEndpoint(SuiViewSettings settings, ViewStateStore store, ObjectMapper mapper,
                                    CustomerService customers, BeanValidation beanValidation) {
        return new SuiViewEndpoint(settings, store, mapper)
                .register(() -> new CustomerPage(customers, beanValidation));
    }

    @Bean
    ApplicationListener<PayloadApplicationEvent<CustomerChangedEvent>> pushCustomerChanges(SuiViewEndpoint views) {
        return ApplicationListener.forPayload(changed -> views.publish(CustomerPage.CUSTOMERS));
    }

    @Bean
    UiAppShell spaShell(SuiServerRenderer renderer) {
        var document = new SuiHtmlDocument(renderer);
        var withSpa = new SuiHtmlDocument.Options(null, "/spa/spa-bootstrap.js", null);
        return (request, page) -> UiResponse.html(document.render(page, withSpa));
    }
}
```

The demo's `CustomerPage` is an ordinary view whose collaborators are Spring
beans, handed in by the factory; its edit dialog is a component,
`CustomerEditComponent`, checked by the bean's annotations through Spring's
own validator:

```java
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
            UiText.of("Edit a customer here; another tab on this page follows by push."),
            table,
            dialog("Edit customer", editor));
}
```

The constructor only keeps the two beans. The dialog's ids are
`customer-edit-dialog`, `customer-edit.name`, `customer-edit.save-action`.

```java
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
```

- **Collaborators** are parameters of the `@Bean` method, and the factory
  closes over them: the endpoint makes a view for every call, so views are
  not beans. Declare the bean as `SuiViewEndpoint`, not `UiEndpoints` —
  Spring matches by the declared type, and whoever calls `publish` needs it.
- **Push without a cycle**: the service publishes a Spring event, a listener
  bean forwards it to `views.publish(...)`; the service never sees the views.
  The page listens to `CustomerPage.CUSTOMERS` and loads the list again in
  that listener.
- **HTML for a browser** needs Handlebars and
  `mindconnect.sui.ssr.enabled=true`, which gives the `SuiServerRenderer`
  bean. Without a `UiAppShell` the page is plain server-rendered HTML — the
  no-JS mode; push and the state in the client need the SPA, which the shell
  adds. The script the shell names is a file of the application,
  `src/main/resources/static/spa/spa-bootstrap.js`; the
  [tutorial](./stateful-tutorial.md#1-a-view-and-its-model) prints it.
- **The owner** is `HttpServletRequest#getUserPrincipal()` — set by Spring
  Security once it is there —, otherwise a random token in the `HttpSession`.
  A `UiRequestCustomizer` bean can name another user.
- **Shutdown**: an open push stream is a running request to Spring's
  graceful shutdown, which then waits for its timeout (30 s by default).

## The demos

Both are in the repository and run from its root. They are on `main` from the
first release that has the stateful modules.

```bash
# the product admin on the JDK server — http://localhost:9094
mvn -pl demo/mc-sui-stateful-demo -am install -DskipTests   # once
mvn -pl demo/mc-sui-stateful-demo exec:java
mvn -pl demo/mc-sui-stateful-demo exec:java -Dexec.args="9194 client"                 # state in the client
mvn -pl demo/mc-sui-stateful-demo exec:java -Dexec.args="9194 server file /tmp/sui-views"  # state in files

# the Spring Boot skeleton — http://localhost:9095
mvn -pl demo/mc-sui-stateful-spring-demo -am install -DskipTests   # once
mvn -pl demo/mc-sui-stateful-spring-demo spring-boot:run
```

Each demo's README says what to look at.

## Other types you will meet

| Type | What it is |
|---|---|
| `SuiStatefulPart<M>` | what `SuiView` and `SuiComponent` share — `render`, `on`, forms, tables, dialogs, toasts, navigation. Not extended directly |
| `UiEventHandler` | the listener behind `click(e -> …)`. It may throw: the request fails, an error toast is shown and the state stays as it was before the event |
| `ViewContext` | what `context()` returns: the instance's id, its route and the call being answered |
| `FormErrors` | where a message goes that only the caller can know — a name already taken. An `EditedRow` is one |
| `RowSaveHandler` | the listener that saves the valid values of a row edited in place |
| `StatefulException` | base of the failures the engine reports |
| `ViewInstance`, `VersionConflictException` | what a `ViewStateStore` keeps, and what its `update` throws on a lost race |

## Where it sits

Stateless pages and stateful views coexist in one application, page by page;
a view can `navigate("/admin/products")` to a controller page and a
controller page can link to a route. Compared with Vaadin Flow, the model is
a JSON document rather than a Java object graph on a sticky node, the
listeners are bound again rather than serialised, and the same view is also a
no-JS site. The same screen written in Swing, in Vaadin Flow and as a view is
in [Compared with Vaadin and Swing](./stateful-compared.md).

Not in this version: loading table rows on scroll.
