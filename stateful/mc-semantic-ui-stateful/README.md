# mc-semantic-ui-stateful

> **Experimental.** The API, the wire format and the stored view state may
> change in any release.

Server-side **stateful views** for semantic-ui. You write a view class with a
model — a plain object holding what the page shows — and plain Java
listeners; the framework keeps the model between requests, renders again
after every event and ships only the difference as a `UiPatch`. No
controller endpoint per button. The model is JSON in a pluggable store, so a
cluster needs no sticky sessions.

```java
@SuiRoute("/counter")
public class CounterPage extends SuiView<CounterPage.Model> {

    public static class Model { int count; }

    @Override protected Model initialModel(RouteParams params) { return new Model(); }

    @Override protected UiNode render(Model model) {
        return UiStack.of(
            UiText.of("Clicked " + model.count + " times"),
            on(UiAction.primary("+1")).click(e -> model.count++));
    }
}
```

That is the whole screen. `GET /counter` opens an instance; a click on *+1*
posts to the framework's one event endpoint, the listener runs, and the
client receives `{"patches":[{"op":"MERGE","targetId":"sui-root~0","attributes":{"text":"Clicked 1 times"}}]}`.
No id was written: the button is `plus-1-action` after its label, the text
`sui-root~0` after its place.

It speaks the core protocol **unchanged**: the browser client, the SSR
renderer and the JavaFX client need nothing new. A view even works without
JavaScript — the same trigger is a native form post and the answer is a
redirect back to the page.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful</artifactId>
</dependency>
```

The views mount on the endpoint framework (`mc-semantic-ui-endpoint`), so
they run on every host it has an adapter for. Register each view with a
factory — nothing is scanned — and add the result to a `UiRouter`:

```java
var views = new SuiViewEndpoint()                       // defaults, in-memory store
        .register(CounterPage::new)                      // path from @SuiRoute
        .register(() -> new ProductsPage(products));     // collaborators through the constructor
UiHttpServer.on(new UiRouter().add(views)).port(8080).start();
```

That is the JDK server (`mc-semantic-ui-endpoint-jdk`). On Spring Boot
(`mc-semantic-ui-endpoint-spring`) a `SuiViewEndpoint` bean is mounted by
itself — see `demo/mc-sui-stateful-spring-demo`. A browser gets HTML
wherever the host renders a `UiPage` as HTML: the core's SSR on Spring,
`UiHttpServer.Builder#html` or a `UiAppShell` on the JDK.

## The model in six sentences

1. **The model holds what the page shows** — the application's own objects
   too: the page of products, the filter, the open tab. `initialModel`
   loads it; listeners change it and load what it shows next; `render` reads
   it, not the repository.
2. **The model is stored as JSON** (its fields, by Jackson), so listeners
   never have to survive between requests: `render` binds them anew —
   buttons, a component's events, topics, all of them. A `transient` field
   is not stored; fill it in `beforeRender`.
3. **Listeners change the model and return nothing.** The framework renders
   again, diffs the new tree against the one the client has, and sends the
   difference — `MERGE` for attributes, `APPEND`/`REMOVE` for list ends,
   `REPLACE` where the structure changed, the whole page when the diff would
   be bigger.
4. **Ids are made for you** from labels, kinds and places in the model, and
   must be unique on the page; a duplicate fails the render.
5. **Render declares a dialog, a listener opens it.** `dialog(title,
   component)` in `render`, `openDialog(component, model)` and
   `closeDialog(component)` in listeners; the user closes it with ×,
   backdrop or Escape by themselves. The open dialogs and their models are
   stored next to the page's model: `{"model":…,"forms":…,"dialogs":…}`.
6. **One instance per tab.** The instance id travels in the URL (`?_v=…`),
   so a reload keeps the model — the listeners of its topics load what may
   have changed meanwhile — and two tabs never share one; or, with the state in the
   client, the tab holds the instance itself.

An event loads the stored model, runs `beforeRender` and render #1 (which
finds the listener), runs the listener — for a push, the topic's listeners —, runs
`beforeRender` and render #2, and diffs.

## API

| Call | What it does |
|---|---|
| `initialModel(params)` | The model of a new instance, with what the page shows first. |
| `beforeRender(model)` | Before every render: fill `transient` fields. Empty by default. |
| `on(node).click(h)` / `.change(h)` / `.input(h)` / `.dblClick(h)` / `.hover(h)` / `.leave(h)` | Binds a listener, returns the node. Two events on one node: call `on()` twice. |
| `onRow(action).click(h)` | For a table row action; the listener gets the row through `e.rowId()`. |
| `on(component.event, value -> …)` | In `render`, where the component is created: what it tells its parent. |
| `on(TOPIC, () -> …)` | In `render`: what the rest of the application announces with `views.publish(TOPIC)`. Also runs when the page is shown again. See [Push](#push). |
| `on(TOPIC)` | In `render`: render again when `TOPIC` is published, nothing to run — for data read in `beforeRender`. |
| `on(table).page(h)` / `.sort(h)` | For a hand-built `UiTable`; `e.intValue("page", 1)`, `e.sortColumn()`, `e.sortDirection()`. |
| `on(upload).upload(h)` | For a `UiUpload` or a `FILE` field; files arrive as `e.attachments()`. |
| `on(drawer).close(h)` / `.stateChange(h)`, `on(drawerGroup).activeChange(h)` | Drawer events; `e.value("state")` is the new state, `e.value("drawer")` the drawer brought to the front. |
| `on(node).payload("form-id").click(h)` | Sends another node's form values instead of the enclosing form's. |
| `dialog(title, component)`, `dialog(name, title, component)` | In `render`: declares a dialog showing a component; shows nothing until opened. Named after the component's class (`CustomerEditComponent` → `customer-edit-dialog`), or `name` for two dialogs of one class. `dialog(model -> title, component)` makes the title from the opened model. |
| `dialog(title, content)` | In `render`: a dialog with plain content, a notice or a confirmation. |
| `openDialog(component, model)`, `openDialog(dialog)` | In a listener: opens a dialog the last render declared; an undeclared one fails at once. |
| `closeDialog(component)`, `closeDialog(dialog)`, `closeDialog()` | In a listener: closes it; the last form closes the dialog the clicked control sits in. Closing a closed one changes nothing. |
| `on(dialog(...)).close(h)` | In `render`, optional: runs when the user closes the dialog (×, backdrop, Escape). |
| `title(String)` | In `render`: the browser title. |
| `toast(...)`, `navigate(url)`, `navigate(OtherView.class[, params])` | In a listener: feedback and leaving the view. |
| `context()` | The instance's id, route and address, and `request()` — the call being answered, for a cookie or a host value. |
| `component.of(part)`, `component.of("name", part)` | In `render`: mounts a `SuiComponent` on a part of the model, returns its tree. |
| `form(binding, bean)` | In `render`: a `UiForm` with the fields of a `FormBinding` showing `bean`, see [Forms](#forms). |
| `table(binding, tableState, rows[, reload[, rowSave]])` | In `render`: a `UiTable` from a `TableBinding`, see [Tables](#tables). |

`UiEvent` carries `nodeId()`, `event()`, `rowId()`, the harvested form as
`payload()` with `value(name)`, `intValue(name, fallback)`, `boolValue(name)`,
`values(name)`, plus `attachments()` (`UiUploadedFile`s) and `principal()`;
`child("address")` is the event as the component at `address` sees it.

## Ids

- A bound node without an id gets `<label>-<kind>`: `plus-1-action`,
  `new-product-action`; a second one in the same part `-2`.
- A form or table is named after its object's path in the model
  (`supplier`, `table`), or `form`/`table` for the part's whole model.
- Any other node without an id is `<parent id>~<n>`, counting the siblings
  without an id, under the root `sui-root`.
- Rows, columns, list items and tree nodes keep the ids you give them.
- In a component every id gets the mount's prefix (`apples.plus-1-action`);
  its root without an id is the prefix. In a dialog the prefix is the
  dialog's name: `product-edit-dialog`, `product-edit.form`, `product-edit.create-action`.
- Two nodes with the same id fail the render, naming the id.

## Components

A private method in the view is enough for a part of one page. When a part
has listeners of its own and is used in several views, or several times on
one page, make it a `SuiComponent<M>` over a part of the page's model: the
same `render(model)`, `beforeRender`, `on`, `onRow`, `form`, `table`,
`dialog`, `toast`, `navigate` and `context()` as a view.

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

// … in the view
@Override protected UiNode render(Model model) {
    var counter = new Counter();                 // created where it is used, mounted three times
    UiStack page = UiStack.of(
            counter.of(model.apples),            // ids apples.plus-1-action, …
            counter.of(model.pears));            // ids pears.plus-1-action, …
    model.baskets.forEach(basket -> page.child(counter.of(basket)));   // baskets.0.plus-1-action
    return page;
}
```

- **Created in `render`**, never a field: a component's constructor takes
  collaborators only, and it holds no state of its own.
- **The model part** is an object of the parent's model, so the page keeps
  one JSON tree. The parent creates it and drops it to remove the
  component; `of(null)` renders nothing.
- **The prefix** is the part's path in the parent's model — field names,
  list indexes, map keys, joined with `.`, found by identity, breadth-first.
  The shortest path wins (an object that is both `selected` and a table row
  is `selected`); two equally short ones are an error. Nested mounts chain:
  `customer.address`.
- **`of("name", part)`** — segments of letters, digits, `-` and `_` joined
  with `.` — names a mount whose part has no path: a `String`, number, enum
  or date, an object outside the model, the parent's whole model. The error
  for these says so.
- **Upwards**, a component declares `final Event<Product> saved = event();`
  and calls `saved.fire(product)` in one of its listeners; firing in
  `render` or outside a listener throws. The parent listens in `render`,
  where it creates the component; the lambda sees the parent's model, and
  runs as the mount that registered it:

```java
var editor = new ProductEditComponent(products);
on(editor.saved, product -> {
    products.save(product.id() == null ? product.withId(UUID.randomUUID()) : product);
    toast(UiToast.success("Saved."));
    closeDialog(editor);
    reload(model);
});
on(editor.cancelled, product -> closeDialog(editor));
// …
                dialog(product -> product.id() == null ? "New product" : "Edit product", editor)); // declared here; opened above
```

*New product* opens it with `openDialog(editor, new Product(null, "", "",
BigDecimal.ZERO))`; the dialog keeps that product until it is closed, so the
page's model has no field for it. A reload shows an open dialog again with
its model and what was typed.

## Forms

Declare a form's fields once — name, label, kind, how to read the value from
an object, rules — and let a `FormBinding` render them showing an object of
the model, read and convert a submit, check it and keep what the user typed:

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

- **The id** is the object's path in the model, or `form` when the object is
  the part's whole model; `form(id, binding, object)` sets one.
- **Kept input.** What is not valid yet stays with the framework, not in
  your model: `abc` in a number field comes back as typed with *Enter a
  number.* It is dropped by a valid submit, and when something else changes
  the object the form shows; then the fields show the object again. In the
  stored view state it sits next to the model, under `forms`.
- **Reading a submit.** `writeRecordIfValid(e, existing)` returns the changed
  copy of a record, `writeBeanIfValid(e, bean)` writes a bean and says
  whether it did, `submit(e)` hands out the typed values for anything else —
  `values.get(EMAIL)`. Each runs the field rules and then the cross-field
  rules (`binding.check(...)`). A message only you can tell afterwards:
  `fieldError(e, SKU, "Already taken.")` or `formError(e, …)`.
  `hasChanges(e, object)` says whether the input means other values. A parent
  reads a child component's form with `e.child("address")`.
- **Kinds**: `text`, `textarea`, `password`, `richtext`, `hidden` (String),
  `integer` (Integer), `decimal`, `currency`, `percent` (BigDecimal), `bool`,
  `date`, `time`, `dateTime` (java.time), `select` (String, one of the
  options), `multiselect` (List of String). Values are read in the browser's
  wire format, the same in every locale (`1234.5`, `2026-03-01`, `08:30`).
  Files come with an `upload` event, not with the form.
- **Rules**: `required`, `min`/`max` (numbers, dates, times — also the
  control's attributes), `minLength`/`maxLength`/`pattern` (text), `check(predicate, message)`.
  Every rule but `required` lets an empty field pass. `customize(field -> …)`
  sets what the binding does not, such as a placeholder or a step.
- Two bound forms on one page need different field names; the same form
  twice goes into a component each.

## Two-way binding

Give every field a setter after its getter — each kind has that overload —
and the binding writes into a bean of the model, as Vaadin's `Binder` does:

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

`writeBean(values, bean)` writes without asking. A field without a setter is
read-only for the bean. The fields show the bean — a change a listener makes
shows too — except while input is kept.

**Records.** Declare the binding with the record's class
(`FormBinding.ofRecord(Product.class, …)`); fields are matched to
components by name and checked when the binding is declared — a name that
matches no component, a `BigDecimal` for a `long`, a field that can be empty
for a primitive (mark it `required()`) fail at once. Components without a
field are copied from `existing`; without one (`null`) they are `null`, `0`
or `false`.

**Validate on change.** `FormBinding.of(...).validateOnChange()` gives every
field a change listener whose payload is that field alone: leaving a field
sends one small request, the field's message appears or goes, and a valid
value is written into a bean (a record's form keeps the input). Only that
field (and what renders from the bean) is patched; what the user typed in
other fields and has not sent stays as it is. Rules across fields wait for
the submit. Needs the SPA; off by default.

**In a row.** A row save gets the `EditedRow` and the row's values:
`writeBeanIfValid(values, row, bean)` writes them into the row's bean (only
the editable columns), `writeRecordIfValid(values, row, existing)` builds the
changed record; a validator's messages land on the row.

## Bean Validation

The add-on `mc-semantic-ui-stateful-validation` checks forms and editable
rows with the Bean Validation constraints of the bound class, like Vaadin's
`BeanValidationBinder`. It brings `jakarta.validation-api` only; add a
provider.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful-validation</artifactId>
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
- **Derived**: `@NotNull`/`@NotEmpty`/`@NotBlank`/`@Size(min ≥ 1)` mark a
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

A `TableBinding` declares a table once — the columns with name, label, how to
read the cell, whether it sorts, and the row id. The model holds a
`TableState` (page, sort, the row being edited) and a `TablePage` (the rows
shown and the total), which `load` fills from a data source asked for
**exactly the rows on screen**:

```java
static final TableBinding<Product> PRODUCT_TABLE = TableBinding.of(product -> product.id().toString(),
        TableColumn.of("sku", "SKU", Product::sku).sortable(),
        TableColumn.editable(ProductEditComponent.NAME).sortable(),     // a FormField: edited in the row
        TableColumn.editable(ProductEditComponent.PRICE).sortable())
    .pageSize(8).loadMore();                                     // leave loadMore() out for pages

public static class Model {
    String query = "";
    TableState table = new TableState();
    TablePage<Product> products;
}

private void reload(Model model) {
    model.products = PRODUCT_TABLE.load(model.table, (offset, limit, sort) ->
            new TablePage<>(products.find(model.query, sort, offset, limit), products.count(model.query)));
}
// … in render
table(PRODUCT_TABLE, model.table, model.products, () -> reload(model),
        (row, values) -> products.byId(UUID.fromString(row.id())).ifPresent(product ->
                products.save(ProductEditComponent.PRODUCT_FORM.writeRecord(values, product))))
        .title("Products (" + model.products.total() + ")")
```

- **`TableState`** is page, sort and the edited row —
  `{"page":2,"sortColumn":"price","sortDirection":"DESC"}`. After a search,
  `model.table.page(1).stopEditing()` and load again.
- **The source** gets `offset`, `limit` and a `TableSort` (`null` while
  unsorted; `sort.column()` is a column's name, `sort.descending()`) and
  returns a `TablePage`. It is asked when you call `load`: in
  `initialModel` and the listeners that change the rows — a topic's included. `load`
  also moves a page past the end back to the last one.
- **Sorting, paging, "Load more"** update the `TableState` and call the
  `reload` you passed. A sortable header sends its column and the next
  direction (the sorted one flips), and the table goes back to page 1. Rows
  filled in `beforeRender` need no reload: `table(binding, state, rows)`.
- **The id** is the `TableState`'s path (`table`), or `table` for a part's
  whole model. With `loadMore()` the table sits in a stack `table-block` with
  the button `table-more`; the patch only `APPEND`s new rows.
- **Your own additions** go onto the returned `UiTable`: a title, actions,
  row actions with `onRow`, a selection mode, `maxHeight`. Row ids are
  page-wide: two tables showing the same items need different row ids.
- **Editing in the row** — a column made with `TableColumn.editable(field)`
  adds an *Edit* button to every row (`table-edit`). It turns that row's
  editable cells into the fields (`table.name`) — same kinds, rules,
  conversion and messages as a `FormBinding` — with *Save* and *Cancel*.
  Errors show under the field in the cell and the input stays; a valid save
  calls the `RowSaveHandler` with the `EditedRow` and the values, then
  `reload`, and the row leaves edit mode — unless the handler put a message
  on the row (`row.fieldError("name", "Taken.")`). `editWith(FORM)` applies
  the form's cross-field rules and validator to a row; a rule reading a
  field the row does not edit is skipped there. *Cancel* restores the row.
  One row at a time: *Edit* on another row drops what was typed in the
  first, and so do sorting and paging. Entering and leaving edit mode is a
  `MERGE` of that row only.
- **Without JavaScript** sorting, paging and *Load more* work (links and
  one-button forms). Editing in the row needs the SPA: a `<form>` cannot span
  the cells of a table row, so a no-JS *Save* would post nothing. Use a
  binding without editable columns there, as the demo does.

### Stored rows or transient rows

The rows above are stored with the model. The other way is a `transient`
field filled before every render:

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
```

To be pushed to, such a page still listens in `render`, with nothing to
load: `on(ProductsPage.PRODUCTS)`. It stores less, but asks the
source twice per event, since an event renders twice. Calls per event, the same with the state on the server and in the
client:

| Rows | Open | Click elsewhere | Sort | Push |
|---|---|---|---|---|
| stored, loaded by the listeners | 1 | 0 | 1 | 1 |
| `transient`, read in `beforeRender` | 1 | 2 | 2 | 2 |

Stored sizes: 8 stored rows next to a counter are 378 characters of JSON on
the server, a 457-character packet in the client; the demo's product page is
an 808 B packet with 8 rows (848 B with its dialog open) and about 1.6 kB
with all 25; the counter page 310 B, the supplier page 361 B.

## Push

A change made elsewhere — another user saves a product, a job finishes —
reaches the open pages that show it, without a click. A `Topic` names the
change, declared once; the page listens to it in `render`, the rest of
the application announces it:

```java
public static final Topic PRODUCTS = Topic.of("products");   // what a change to the products is published as

on(PRODUCTS, () -> reload(model));     // published anywhere; also runs when the page is shown again

products.onChange(() -> views.publish(ProductsPage.PRODUCTS));   // any thread; returns at once
```

`on(topic, listener)` subscribes the page and is what it does — the verb of a
component's event, for something from elsewhere. A topic name is letters,
digits and `_ . : -`, matched exactly, and carries no data. A component may
listen too, in its `render`; its listener runs only while the component is
mounted. The page listens to the topics of itself and of the
components its last render mounted. Since a page may miss a publish while it
is not open, the listeners of its topics also run when it is shown again (a
reload, the back button); data no topic covers is as old as the last listener
that loaded it.

**Notify, then fetch.** A publish renders nothing. It tells each listening
page over the page's push stream (an SSE `trigger` event naming the topic),
and the page fires it — `POST <base>/{instance}/sui-topic/<topic>` — like a
click: through the client's trigger queue, with the packet when the client
keeps the state. The engine renders, runs the listeners of that topic and no
others, renders again, diffs and answers with the patch — empty when nothing
the page shows changed. One mechanism for both state locations, no race with
a click, and the version check stays meaningful; the price is one round trip
per push.

**The stream.** A page that listens to a topic names one push stream in
`UiPage.activeStreams` (channel `sui-push-<page id>`); the SPA opens it, a
server-rendered page hands it over in `#sui-active-streams`. One connection
per open page with topics; a heartbeat every 20 s keeps it and finds a page
that has gone. When a later render mounts components with other topics, the
open stream follows on the server; a page that listens for the first time is
answered with the whole page, since only a page opens a stream. Per topic,
publishes a page has been told about but not yet fired are one more trigger,
not one per publish; two topics published together are two triggers. A
stream that breaks (sleep, network) is opened again by the next page the
client applies — a navigation or a reload; the core client does not retry
one on its own.

**Trust.** The stream is served to the page's owner only, and only for the
topics the page's last render listened to. On the server the address names the
instance, and the topics come from rendering its stored model on connect. In
the client the address carries a token signed with the packet's key —
`p1.<body>.<signature>`: page id, owner tag, issue time, topics; nothing is
stored.

**What a push diffs against.** On the server: the page stored with the
instance — the page the client has —, so the answer is a real patch with the
changed rows. In the client: the packet holds only a hash of the client's
page, and the data has moved on, so the answer is the whole page. That is
correct but replaces the screen: an open dialog is drawn anew and input not
yet sent is lost. Keep the state on the server for pages that are pushed to
while people type.

**Input not yet sent.** A patch touches only what changed: a field, dialog or
row the push did not change keeps what the user typed — a change to one row
of a table redraws that row alone. One exception, the core client's: a node
that is replaced keeps only the focused field's value.

**Clusters.** `PushBus` is the SPI between `publish` and the open streams:
topic names as strings, `publish(name)` and `subscribe(listener)`. The shipped `InMemoryPushBus`
reaches the pages connected to this node only; a cluster passes a bus over
something all nodes share (`new SuiViewEndpoint(settings, store, bus, mapper)`).

No push without JavaScript, and no polling fallback. The JavaFX client fires
the trigger too, but does not send a client-kept packet.

## Configuration

`SuiViewSettings`, passed to `new SuiViewEndpoint(settings, store, mapper)`:

```java
return SuiViewSettings.defaults()               // the values below
        .withEventBasePath("/sui/s")     // where listeners post to
        .withInstanceParam("_v")         // query parameter carrying the instance id
        .withIdleTimeout(Duration.ofMinutes(30))  // an instance untouched this long is dropped
        .withMaxInstancesPerOwner(50)
        .withFullPageThreshold(0.6)      // patch/page size ratio above which the page is sent
        .withReapInterval(Duration.ofMinutes(1)) // idle instances are swept by the next call after this
        .withStateLocation(StateLocation.SERVER) // or CLIENT, with a key: see below
        .withMaxClientStateBytes(4096);  // the cap on the packet when the client keeps the state
```

No thread is started for housekeeping: idle instances are swept on the next
call once the reap interval has passed. Push keeps one daemon thread for its
heartbeats, started with the first stream, and sends on virtual threads.

## State in the client

With `.withStateLocation(StateLocation.CLIENT).withClientStateKey(key)` the
server keeps nothing: every answer hands the client the whole instance as a
signed packet in the `Sui-View-State` header, the page asks the SPA to send it
back (`UiPage.requestHeaders`), and the next event brings it along. The view
class is the same. The packet is `1.<body>.<signature>` — the deflated JSON
of route, view class, address, a keyed owner tag, version, issue time, a hash
of the page the client got, and the view state (the model and kept form
input); HMAC-SHA256 over the rest, both base64url. Render #1 of the incoming
model is the old page; when its hash differs from the packet's (the data
moved on), the answer is the whole page.

Limits: the packet is capped at `maxClientStateBytes` (4096 encoded, inside
Tomcat's 8 KB header limit). A bigger one fails naming the view, the size
and the remedy: mark the model's fields with loaded data `transient` and
fill them in `beforeRender`, keep fewer rows in it, or keep the state on the
server (sizes to expect: [Stored rows or transient rows](#stored-rows-or-transient-rows)).
It is signed, not encrypted — put nothing secret in the model; a reload
starts from `initialModel`; a push answers with the whole page (see
[Push](#push)); it needs the browser SPA (a no-JS form post finds its page
expired, the JavaFX client does not send the packet). Without a key the
endpoint is not built. A forged packet is answered like an expired instance
and logged once at WARN, without its content.

## Stores

Where the instances live when the server keeps the state is a
`ViewStateStore`. Three ship:

| Store | Survives a restart | Nodes | Use it for |
|---|---|---|---|
| `InMemoryViewStateStore` (default) | no | one | development, tests, a single node where a restart may start pages over |
| `FileViewStateStore(Path)` | yes | one | a single node: one JSON file per instance in a directory |
| `PostgresViewStateStore(DataSource)` | yes | many | a cluster: one table, every node serves every instance — module `mc-semantic-ui-stateful-postgres` |

```java
var store = new FileViewStateStore(Path.of("/var/lib/myapp/views"));
var views = new SuiViewEndpoint(SuiViewSettings.defaults(), store, mapper);

var store = new PostgresViewStateStore(dataSource);   // the application's pool and driver
store.createSchema();                                 // idempotent; or the DDL in your migrations
var views = new SuiViewEndpoint(SuiViewSettings.defaults(), store, mapper);
```

**File store.** Writes go to a temporary file that is moved into place
atomically, so a crash leaves the old or the new instance, never half of one;
a file that does not parse is skipped with one warning. Owner, version and
last touch of every instance are kept in an index in memory, read from the
files at start, so `update` checks the version, and the idle sweep and the
per-owner limit decide, without opening files. One store per directory, one
JVM: it has no lock across processes.

**PostgreSQL store.** Plain JDBC, no pool of its own, the driver comes with
the application. `update` is one `UPDATE … WHERE id = ? AND version = ?`, the
sweep and the per-owner limit are one `DELETE` each on an index. The table and
its indexes exist only after `createSchema()` (or the DDL in the
[module README](../mc-semantic-ui-stateful-postgres/README.md)).

**Sizing.** Each open tab is one instance, and it carries the last page the
tab got next to the model — a table view can mean tens of kilobytes per tab.
The idle timeout (30 minutes) and `maxInstancesPerOwner` (50) bound it; the
idle sweep runs on the next call after every `reapInterval`, with any store.

**Owners.** An anonymous owner is a token in the host's session. For an open
page to survive a restart, the session must survive it too — or the users
sign in, which makes the principal the owner.

## Clustering

`ViewStateStore` is the SPI: `load`, `insert`, `update` (compare-and-set on a
version), `delete`, `expireIdle`, `trimOwner`. A shared store (PostgreSQL,
or one of your own) makes every node able to serve every event,
and the version check catches the rare race — the event is applied once more
against the fresh model, and only a second loss is reported to the client.
Instances are bound to their owner (the principal, or a random token kept in
the `UiSession` for anonymous users) and cannot be reached by anyone else.

## What is not in this version

- The JavaFX client does not apply patches to list items or table rows yet
  (they are not in its id index); the browser client does.
- A bound table loads more with a button, not on scroll: the core client
  has no scroll trigger for a table yet.
- A form with several buttons submits to its first action's URL on the no-JS
  path; that is the core's SSR form rendering, not this module's.

See `demo/mc-sui-stateful-demo` for the shop's product admin as views,
`demo/mc-sui-stateful-spring-demo` for the same model style on Spring Boot,
and `doc/concept.md` for where this sits next to Vaadin Flow.
