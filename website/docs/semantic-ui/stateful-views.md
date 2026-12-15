---
title: Stateful views
sidebar_position: 12
---

# Stateful views (server-side state, Vaadin-style)

Everything else in semantic-ui is stateless: a controller returns a `UiPage`
or a `UiPatch`, and the next request starts from nothing. **Stateful views**
add a second way to program the same UI, in the add-on module
`mc-semantic-ui-stateful`:

- you write a **view class** with a small **state** object and a `render`
  method that builds the tree with the usual builders;
- you attach **Java listeners** to nodes — `on(button).click(e -> …)` — no
  controller endpoint per action;
- the framework keeps the state between requests, re-renders after every
  event and sends **only the difference** as a `UiPatch`.

The browser client, the SSR renderer and the JavaFX client need nothing new:
a listener is an ordinary trigger to one generic endpoint, and the answer is
an ordinary patch. A view even works without JavaScript.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-stateful</artifactId>
</dependency>
```

## A view

```java
@SuiRoute("/products")
public class ProductsView extends SuiView<ProductsView.State> {

    /** Everything that lives between requests. Plain JSON-able class. */
    public static class State {
        String query = "";
        int page = 1;
        String editing;      // product id in the dialog, null = closed
    }

    private final ProductRepository products;   // from the factory, never persisted

    public ProductsView(ProductRepository products) { this.products = products; }

    @Override protected State initialState(RouteParams params) {
        State s = new State();
        s.query = params.query("q", "");
        return s;
    }

    @Override protected UiNode render(State s) {
        if (s.editing != null) dialog(editDialog(s));          // an open dialog is state

        UiForm search = UiForm.of("search", null)
            .field(UiField.text("q", "Search", s.query).asEditable())
            .action(on(UiAction.primary("go", "Search")).click(e -> {
                s.query = e.value("q", "");                    // the form travels with the event
                s.page = 1;
            }));

        UiTable table = UiTable.of("products", "Products")
            .column(UiColumn.of("sku", "SKU"))
            .column(UiColumn.of("name", "Name"))
            .rowAction(onRow(UiAction.secondary("edit", "Edit")).click(e -> s.editing = e.rowId()))
            .rowAction(onRow(UiAction.danger("del", "Delete").confirm("Delete?")).click(e -> {
                products.delete(UUID.fromString(e.rowId()));
                toast(UiToast.success("Deleted."));
            }))
            .paginate(s.page, 8, products.count(s.query));
        on(table).page(e -> s.page = e.intValue("page", 1));
        products.find(s.query, s.page, 8).forEach(p -> table.row(Map.of(
            "id", p.id().toString(), "sku", p.sku(), "name", p.name())));

        return UiStack.of("products-page").child(search).child(table);
    }
}
```

Views are registered with a factory — nothing is scanned — on a
`SuiViewEndpoint`, which mounts on the endpoint framework like any other
endpoints, so the same views run on Spring and on the JDK's own server:

```java
var views = new SuiViewEndpoint()
        .register(CounterView::new)
        .register(() -> new ProductsView(products));
var router = new UiRouter().add(views);               // JDK: UiHttpServer.on(router).start()
```

On Spring Boot the endpoint is a bean and no router is built by hand, see
[With Spring Boot](#with-spring-boot).

`GET /products` opens an instance and lands on `/products?_v=<id>`. From
then on every listener posts to `/sui/s/<id>/<node>/<event>` and gets back the
patch that brings the page up to date — a click on *Search* is one `MERGE`
per changed text plus the table's changed rows.

## The model

**`render(state)` is a pure function of the state.** It is called again after
every event and re-binds every listener while it runs. Listeners therefore
never have to survive between requests — they are ordinary lambdas — and only
the state does, as JSON. This is what makes the mode cluster-capable: any node
can load the state, render, and apply the event.

**Handlers change state and return nothing.** Toasts, navigation and dialogs
are not return values: `toast(...)` and `navigate(...)` are intents recorded
for this one response, and a dialog is declared in `render` because "open" is
a fact about the state. Closing one is an event: the ×, the backdrop and
Escape fire `on(dialog).close(e -> s.editing = null)`; a dialog without a
close listener stays open (`UiDialog.withId(id, title, node)` builds one
with its id).

**The diff runs on the JSON.** After the handler, the new tree is compared
with the one the client has: the one it last received, with what the user
typed into the fields the handler read — so a form the handler cleared is
cleared on the screen, and input nobody read is left alone. Property by
property: a changed
attribute is a `MERGE` naming just that attribute, a child appended to a
stack or a row appended to a table is an `APPEND`, a removed child a `REMOVE`,
anything structural a `REPLACE` of the parent. Because it looks at the JSON
shape, it works for every node type — extensions included — with no per-type
code. If the patch would be bigger than 60 % of the page, the page is sent.

**Ids are the addresses.** Every node that receives events needs an id, and
ids should be unique on the page and stable across renders: derive them from
your data (`"order-" + order.id()`), never from a counter. A node whose id
changes on every render costs a `REPLACE` on every event.

**One instance per tab.** The instance id travels in the URL (`?_v=…`). A
reload keeps the state; the back button lands on the instance the URL names;
two tabs on the same route are two instances. Idle instances are dropped
after 30 minutes (configurable); an event on a gone instance reopens the
route and says so in a toast.

## Binding events

| Call | Meaning |
|---|---|
| `on(node).click(h)` | Also `.dblClick`, `.change`, `.input`, `.hover`, `.leave`. Returns the node, so it chains into the builders. |
| `onRow(action).click(h)` | Table row action; `e.rowId()` is the row. |
| `on(table).page(h)` | Pagination; `e.intValue("page", 1)` is the target page. Call `table.paginate(...)` first. |
| `on(table).sort(h)` | Sortable headers; `e.sortColumn()` and `e.sortDirection()` are what the header asks for. |
| `on(upload).upload(h)` | `UiUpload` drop zone or `FILE` field; `e.attachments()` has the files. |
| `on(dialog).close(h)` | The user closed the `UiDialog` — ×, backdrop, Escape. Without it the dialog cannot be closed by the user. |
| `on(drawer).close(h)` / `.stateChange(h)` | `UiDrawer`; `e.value("state")` is `OPEN`, `MINIMIZED` or `CLOSED`. `on(group).activeChange(h)` for a `UiDrawerGroup`, `e.value("drawer")` is the drawer in front. |
| `on(node).payload("other-form").click(h)` | Send another node's form values instead of the enclosing form's. |

`UiEvent` gives you the node, the event, the row, the harvested form
(`value`, `intValue`, `boolValue`, `values`), the attachments and the
principal; `e.child("address")` is the event as the child component named
`address` sees it, so a parent can submit a child's form.

## Components

A private method of the view is enough for a part of one page. A part with
state and listeners of its own, used in several views or several times on
one page, is a `SuiComponent<S>` — the same `render(state)`, `on`, `onRow`,
`dialog`, `toast`, `navigate` and `context()` as a view:

```java
public class ClickCounter extends SuiComponent<ClickCounter.State> {
    public static class State { int count; }
    private final String label;
    public ClickCounter(String label) { this.label = label; }

    @Override protected UiNode render(State s) {
        return UiStack.of(id("root"))
            .child(UiText.of(id("count"), label + ": " + s.count))
            .child(on(UiAction.secondary(id("inc"), "+1")).click(e -> s.count++));
    }
}

// in the view, State has `ClickCounter.State apples = new ClickCounter.State(), pears = …`
page.child(child("apples", s.apples, new ClickCounter("Apples")))
    .child(child("pears", s.pears, new ClickCounter("Pears")));
```

**State is a field of the parent's state**, so the page stays one JSON tree;
the parent creates it, and drops it to remove the component. **Ids** come
from `id(...)`: `child("apples", …)` makes `id("inc")` the page-wide
`apples.inc`, and nesting goes on (`editor.line-7.save`). A field's id is its
form name, so two instances never mix their values, and the component's
handlers read them by the local name — `e.value("name")`. **Upwards**, a
component calls plain callbacks its parent set while building it
(`new ProductEditor(products).onFinished(() -> s.editor = null)`); a change
to the parent's state shows in the same patch. **Lists**: one component per
item, named after the data — `child("line-" + line.id(), …)` — with the
states in a map or list of the parent's state. Each wire, step by step with a
running example, is in [Components: wiring parent and child](./stateful-components.md).

## Forms

A `FormBinding` declares a form's fields once — name, label, kind, how to read
the value from an object, rules — and does the rest: the fields with the
user's last input and a message each, reading and converting a submit,
checking it.

```java
static final FormField<Product, String> NAME = FormField.text("name", "Name", Product::name).required();
static final FormField<Product, BigDecimal> PRICE = FormField.decimal("price", "Price", Product::price)
        .required().min(BigDecimal.ZERO, "Price must be ≥ 0.");
static final FormBinding<Product> PRODUCT_FORM = FormBinding.of(NAME, PRICE);

// State has `FormState form`, opened with PRODUCT_FORM.stateOf(product)
return form("form", PRODUCT_FORM, s.form)
    .action(on(UiAction.primary(id("save"), "Save")).click(e -> PRODUCT_FORM.submit(e, s.form)
        .ifPresent(v -> products.save(product.with(v.get(NAME), v.get(PRICE))))));
```

The `FormState` in your state is plain JSON: the input as sent and the
messages, so `abc` in a number field comes back as typed with *Enter a
number.* beneath it. `submit` returns the typed values when every field and
every cross-field rule (`PRODUCT_FORM.check(...)`) passes, and clears the
messages; otherwise it leaves them in the state. A message only the
application can know goes in by field — `s.form.fieldError(EMAIL, "Taken.")`
—, and `s.form.input(COUNTRY, "DE")` pre-fills one field in the field's own
spelling (string variants by name exist for adapters). `submit` never writes
into your object — build a record from `v.get(...)` or call a bean's setters,
or let the binding write ([Two-way binding](#two-way-binding)).
Kinds are text, textarea, password, richtext, hidden, integer, decimal,
currency, percent, bool, date, time, dateTime, select and multiselect, read
in the browser's own format; rules are `required`, `min`/`max`,
`minLength`/`maxLength`, `pattern` and `check(predicate, message)`. Inside
a component the ids are namespaced like any other, so the same form can sit
on a page twice.

## Two-way binding

`submit` hands back values and leaves the object alone. To have the binding
write them, as Vaadin's `Binder` does, give every field a setter after its
getter — each kind has that overload — and write into a bean:

```java
static final FormField<Supplier, String> NAME =
        FormField.text("name", "Name", Supplier::getName, Supplier::setName).required();
static final FormField<Supplier, Integer> LEAD_DAYS =
        FormField.integer("leadDays", "Lead time", Supplier::getLeadDays, Supplier::setLeadDays).min(1);
static final FormBinding<Supplier> SUPPLIER_FORM = FormBinding.of(NAME, LEAD_DAYS);

// click: writes only if every check passed; on any message the bean is untouched
if (SUPPLIER_FORM.writeBeanIfValid(e, s.form, supplier)) suppliers.save(supplier);
```

`writeBean(values, bean)` writes without asking; `hasChanges(formState, bean)`
says whether the input means other values than the bean holds. A field
without a setter is read-only for the bean.

**Records.** Declare the binding with the record's class; fields are matched
to components by name and checked when the binding is declared — a name
that matches no component, a `BigDecimal` for a `long`, a field that can be
empty for a primitive (mark it `required()`) fail at once:

```java
static final FormBinding<Product> PRODUCT_FORM = FormBinding.ofRecord(Product.class, SKU, NAME, PRICE);

PRODUCT_FORM.writeRecordIfValid(e, s.form, existing).ifPresent(products::save);  // a copy with changes
```

Components without a field are copied from `existing`; without one (`null`)
they are `null`, `0` or `false`.

**The bean in the state.** A view may keep the bean it edits in its own
state, next to the form state, and show it:

```java
public static class State {
    public Supplier supplier = new Supplier();   // a plain bean: Jackson keeps it by getters and setters
    public FormState form = new FormState();
}

form("supplier", SUPPLIER_FORM, s.form, s.supplier)
        .action(on(UiAction.primary("save", "Save")).click(e -> SUPPLIER_FORM.writeBeanIfValid(e, s.form, s.supplier)));
```

The fields show the bean — a change a handler makes to it shows too —,
except while the form state has messages: then they show the input as
typed, so nothing is lost. Invalid input lives only in the `FormState`,
never in the bean.

**Validate on change.** `FormBinding.of(...).validateOnChange()` gives every
field a change listener whose payload is that field alone: leaving a field
sends one small request, the field's message appears or goes, and in a form
shown with a bean a valid value is written into it. Only that field (and what
renders from the bean) is patched; what the user typed in other fields and
has not sent stays as it is. Rules across fields wait for the submit. Needs
the SPA; off by default.

**In a row.** `onRowSave` hands over the row's values;
`writeBeanIfValid(values, table.rowForm(), bean)` writes them into the row's
bean (only the editable columns), `writeRecordIfValid(values, …, existing)`
builds the changed record.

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
static final FormBinding<Supplier> SUPPLIER_FORM = BeanValidation.of(validator)
        .bind(Supplier.class, FormBinding.of(NAME, EMAIL, LEAD_DAYS).validateOnChange());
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

A `TableBinding` declares a table once — columns with name, label, how to
read the cell and whether it sorts, and the row id — and renders it from a
data source that is asked only for the rows on screen. Page, sort and the row
being edited live in a small `TableState`; the rows never go into the state.

```java
static final TableBinding<Product> PRODUCT_TABLE = TableBinding.of(p -> p.id().toString(),
        TableColumn.of("sku", "SKU", Product::sku).sortable(),
        TableColumn.editable(NAME).sortable(),                  // a FormField: edited in the row
        TableColumn.editable(PRICE).sortable())
    .pageSize(8).loadMore();                                    // leave loadMore() out for pages

// State has `TableState table = new TableState()`
BoundTable products = table("products", PRODUCT_TABLE, s.table, (offset, limit, sort) ->
        new TableDataSource.Page<>(repo.find(sort, offset, limit), repo.count()))
    .onRowSave((rowId, v) -> repo.update(rowId, v.get(NAME), v.get(PRICE)));
products.table().rowAction(onRow(UiAction.danger("delete", "Delete")).click(e -> repo.delete(e.rowId())));
page.child(products.node());
```

- **Sorting.** A sortable header sends its column and the next direction —
  the sorted one flips —; the table goes back to page 1 and shows the marker.
  The source gets a `TableSort` (`null` while unsorted).
- **Data source.** `(offset, limit, sort) → items + total`, asked once per
  render. With pages it is the page shown; the pagination footer appears
  once there is more than one page.
- **Load more.** With `loadMore()` a button below the table asks for one page
  more; the source is asked for everything loaded so far, and the patch
  appends only the new rows. Place `node()` — table and button. Loading on
  scroll would need a scroll trigger in the core client, which it does not
  have yet.
- **Editing in the row.** An editable column names its `FormField`. *Edit*
  turns that row's editable cells into the fields; *Save* checks and converts
  like a `FormBinding` — errors under the field in the cell, input kept —
  and hands the typed values and the row id to `onRowSave`; *Cancel*
  restores the row. One row at a time: editing another row, sorting or
  paging drops unsaved input. Entering and leaving edit mode is a `MERGE` of
  that row only. A save handler keeps the row in edit mode by putting a
  message into `s.table.rowForm()`. `editWith(FORM)` edits rows with the
  rules and validator of the form the fields are declared in — cross-field
  rules and Bean Validation included; a rule reading a field that is not an
  editable column is skipped in the row, and a message for the whole form
  shows on the row's first editable cell.
- **Limits.** Row ids are page-wide: two tables with the same items need
  different row ids. Editing in a row needs the SPA — a `<form>` cannot span
  a table row's cells, so without JavaScript use a binding without editable
  columns; sorting, paging and *Load more* work without JavaScript.

## Without JavaScript

The SSR renderer turns the same trigger into a native `<form method="post">`.
The endpoint applies the event and answers `303 See Other` back to the
instance, whose `GET` renders the new state; toasts wait in the store for
that page. This needs the state on the server (see below). Nothing to configure beyond what renders any page as HTML on
your host. The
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
  the next event brings it along. Render #1 of the incoming state is the page
  the client is showing; if the data behind the view moved on since, the
  answer is the whole page instead of a patch. No store, no sweeping, no
  per-owner limit, no version conflicts.

```java
byte[] key = …;   // ≥ 32 random bytes, the same on every node, from your secrets
var views = new SuiViewEndpoint(SuiViewSettings.defaults()
                .withStateLocation(SuiViewSettings.StateLocation.CLIENT)
                .withClientStateKey(key),
        new InMemoryViewStateStore(), mapper)            // the store stays empty
        .register(CounterView::new);
```

Pick `CLIENT` for small states and many users — nothing to store, nothing to
share between nodes. Stay on `SERVER` when the state is large, must not be
seen, must survive a reload, or no-JS browsers matter. The limits:

- **Size.** The packet is capped (`maxClientStateBytes`, 4096 encoded, to fit
  the 8 KB header limit of Tomcat with room for cookies). A bigger state is a
  programming error: the call fails naming the view and the size.
- **Nothing secret.** The packet is signed (HMAC-SHA256), not encrypted: the
  user can read the state, but not change it. It is bound to the owner, the
  route's view class and the idle timeout; anything else finds the page
  expired, the same answer the server mode gives.
- **Reload.** The address names the view, not an instance: a reload starts
  from `initialState`, with the route's query parameters.
- **Push.** A push that changed something is answered with the whole page, see [Push](#push).
- **JavaScript.** It needs the browser SPA. A form post without JavaScript
  has no packet to send and lands on a fresh page; the JavaFX client does not
  send the packet either. Without a key the endpoint refuses to be built.

## Push

A change made elsewhere reaches the open pages that show it, without a click.
The view declares its interest in `render`; the application announces the
change:

```java
@Override protected UiNode render(State s) {
    subscribe("products");                  // like dialog(...): declared again every render
    …
}

products.onChange(() -> views.publish("products"));   // any thread; returns at once
```

A topic is a plain string — `"order-" + id` for one order — matched exactly.
Components call `subscribe` the same way.

**Notify, then fetch.** `publish` renders nothing on its own. It tells every
subscribed page to refresh, over one SSE stream per page (a `trigger`
event); the page fires its refresh event like a click, and the normal path
renders, diffs and answers with the patch — an empty one when nothing on the
page changed. This works the same in both state locations (with the state in
the client the server has nothing to render from until the page sends its
packet), goes through the client's trigger queue so it cannot race a click,
and keeps the version check meaningful. It costs one round trip per push.
Publishes in a burst before the page refreshed are one refresh.

**The stream** is named in the page's `activeStreams`, so the SPA opens it,
and follows on the server when a later render declares other topics; a page
that subscribes for the first time is answered with the whole page. It is
served to the page's owner only and only for the topics its render declared:
on the server by rendering the stored state when the stream is opened, in the
client through a token in its address signed with the packet's key. A
heartbeat every 20 seconds keeps it open and frees the connection of a page
that has gone. A stream lost to sleep or the network is opened again by the
next page the client applies (a navigation, a reload).

**What a refresh shows.** With the state on the server, the patch is diffed
against the page the client has: only what changed — a field, an open
dialog, a row being edited keep what the user typed unless the push changed
them (a change to one row of a table redraws that row alone). With the state
in the client, the packet holds only a hash of the page, so a push that
changed something is answered with the whole page: correct, but the screen is
drawn anew and unsent input is lost.

**Limits.** The shipped `InMemoryPushBus` reaches pages connected to this
node; a cluster passes a `PushBus` over something all nodes share. No push
without JavaScript, and no polling fallback.

## Configuration and clustering

```java
new SuiViewEndpoint(SuiViewSettings.defaults()      // /sui/s, _v, 30 min idle, 50 per owner, 0.6, sweep every minute
                .withIdleTimeout(Duration.ofMinutes(10)),
        new InMemoryViewStateStore(), mapper);
```

`ViewStateStore` is the SPI for where instances live. A shared store lets
every node of a cluster serve every event — no sticky sessions. The
store's version check catches a lost race; the event is applied once more
against the fresh state before the client is told to reload. Idle instances
are swept by the next call once the reap interval has passed; no thread is
started. Instances are bound to the principal (or a random token in the
session when anonymous) and invisible to anyone else.

### Stores

| Store | Survives a restart | Nodes | When |
|---|---|---|---|
| `InMemoryViewStateStore` (default) | no | one | development, tests, a single node where a restart may start pages over |
| `FileViewStateStore(Path)` | yes | one | a single node: one JSON file per instance in a directory |
| `PostgresViewStateStore(DataSource)` | yes | many | a cluster: one table shared by every node (module `mc-semantic-ui-stateful-postgres`) |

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
the idle sweep and the per-owner limit are one indexed `DELETE` each. State
and page are `text` — nothing queries inside them. The DDL is in the module's
README.

**Sizing.** Every open tab is one instance, holding the last page it got next
to the state — a table view can be tens of kilobytes per tab. The idle
timeout and `maxInstancesPerOwner` bound the total; the usual idle sweep
cleans up with any store.

**Owners after a restart.** An anonymous owner is a token in the host's
session: for a page to survive a restart the session must survive it too, or
the user signs in and the principal is the owner.

## With Spring Boot

With `mc-semantic-ui-endpoint-spring` on the classpath, every `UiEndpoints`
bean is mounted on Spring MVC by itself — and `SuiViewEndpoint` is one. The
rest is ordinary Spring configuration; the
[stateful Spring demo](https://github.com/mindconnect-ai/mc-semantic-ui/tree/main/demo/mc-sui-stateful-spring-demo)
has all of it in one class:

```java
@Configuration
@EnableConfigurationProperties(StatefulViewConfiguration.ViewProperties.class)
public class StatefulViewConfiguration {

    @ConfigurationProperties("demo.views")
    public record ViewProperties(@DefaultValue("SERVER") StateLocation stateLocation,
                                 String clientStateKey, @DefaultValue("30m") Duration idleTimeout) { }

    @Bean SuiViewSettings suiViewSettings(ViewProperties p) {
        var settings = SuiViewSettings.defaults().withStateLocation(p.stateLocation()).withIdleTimeout(p.idleTimeout());
        if (p.clientStateKey() != null && !p.clientStateKey().isBlank()) {
            settings = settings.withClientStateKey(Base64.getDecoder().decode(p.clientStateKey()));  // from an env variable
        }
        return settings;
    }

    @Bean ViewStateStore viewStateStore() { return new InMemoryViewStateStore(); }

    @Bean BeanValidation beanValidation(jakarta.validation.Validator validator) {   // Spring Boot's own
        return BeanValidation.of(validator);
    }

    @Bean SuiViewEndpoint suiViewEndpoint(SuiViewSettings settings, ViewStateStore store, ObjectMapper mapper,
                                          CustomerService customers, BeanValidation beanValidation) {
        return new SuiViewEndpoint(settings, store, mapper)
                .register(() -> new CustomerPage(customers, beanValidation));
    }

    @Bean ApplicationListener<PayloadApplicationEvent<CustomerChangedEvent>> pushCustomerChanges(SuiViewEndpoint views) {
        return ApplicationListener.forPayload(changed -> views.publish(CustomerPage.TOPIC));
    }

    @Bean UiAppShell spaShell(SuiServerRenderer renderer) {
        var document = new SuiHtmlDocument(renderer);
        var withSpa = new SuiHtmlDocument.Options(null, "/spa/spa-bootstrap.js", null);
        return (request, page) -> UiResponse.html(document.render(page, withSpa));
    }
}
```

- **Collaborators** are parameters of the `@Bean` method, and the factory
  closes over them: the endpoint makes a view for every call, so views are
  not beans. Declare the bean as `SuiViewEndpoint`, not `UiEndpoints` —
  Spring matches by the declared type, and whoever calls `publish` needs it.
- **Push without a cycle**: the service publishes a Spring event, a listener
  bean forwards it to `views.publish(...)`; the service never sees the views.
- **HTML for a browser** needs Handlebars and
  `mindconnect.sui.ssr.enabled=true`, which gives the `SuiServerRenderer`
  bean. Without a `UiAppShell` the page is plain server-rendered HTML — the
  no-JS mode; push and the state in the client need the SPA, which the shell
  adds.
- **The owner** is `HttpServletRequest#getUserPrincipal()` — set by Spring
  Security once it is there —, otherwise a random token in the `HttpSession`.
  A `UiRequestCustomizer` bean can name another user.
- **Shutdown**: an open push stream is a running request to Spring's
  graceful shutdown, which then waits for its timeout (30 s by default).

## Where it sits

Stateless pages and stateful views coexist in one application, page by page;
a view can `navigate("/admin/products")` to a controller page and a
controller page can link to a route. Compared with Vaadin Flow, the state is
a JSON document rather than a Java object graph on a sticky node, the
listeners are re-bound rather than serialised, and the same view is also a
no-JS site. The same screen written in Swing, in Vaadin Flow and as a view is
in [Compared with Vaadin and Swing](./stateful-compared.md).

Not in this version: loading table rows on scroll.
