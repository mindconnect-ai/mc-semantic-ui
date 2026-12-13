# mc-semantic-ui-stateful

Server-side **stateful views** for semantic-ui. You write a view class with
plain Java listeners; the framework keeps its state between requests,
re-renders after every event and ships only the difference as a `UiPatch`.
No controller endpoint per button. The state is JSON in a pluggable store, so
a cluster needs no sticky sessions.

```java
@SuiRoute("/counter")
public class CounterView extends SuiView<CounterView.State> {

    public static class State { int count; }

    @Override protected State initialState(RouteParams params) { return new State(); }

    @Override protected UiNode render(State s) {
        return UiStack.of("counter")
            .child(UiText.of("count", "Clicked " + s.count + " times"))
            .child(on(UiAction.primary("inc", "+1")).click(e -> s.count++));
    }
}
```

That is the whole screen. `GET /counter` opens an instance; a click on *+1*
posts to the framework's one event endpoint, the handler runs, and the client
receives `{"patches":[{"op":"MERGE","targetId":"count","attributes":{"text":"Clicked 1 times"}}]}`.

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
        .register(CounterView::new)                      // path from @SuiRoute
        .register(() -> new ProductsView(products));     // collaborators through the constructor

// JDK server (mc-semantic-ui-endpoint-jdk)
UiHttpServer.on(new UiRouter().add(views)).port(8080).start();

// Spring Boot (mc-semantic-ui-endpoint-spring): a UiEndpoints bean is mounted by itself
@Bean UiEndpoints views(ProductRepository products) {
    return new SuiViewEndpoint().register(() -> new ProductsView(products));
}
```

A browser gets HTML wherever the host renders a `UiPage` as HTML: the core's
SSR on Spring, `UiHttpServer.Builder#html` or a `UiAppShell` on the JDK.

## The model in five sentences

1. **`render(state)` is a pure function.** It is called again after every
   event and re-binds every listener while it runs; listeners never have to
   survive between requests. Only the state does, as JSON.
2. **Handlers change state and return nothing.** The framework renders again,
   diffs the new tree against the one the client has, and sends the
   difference — `MERGE` for attributes, `APPEND`/`REMOVE` for list ends,
   `REPLACE` where the structure changed, the whole page when the diff would
   be bigger.
3. **Ids are the addresses.** Every node that receives events needs an id;
   ids should be unique on the page and stable across renders — derived from
   your data, never from a counter.
4. **An open dialog is state.** Decide in `render` whether to call
   `dialog(...)`; the diff opens or closes it on the client. The user closing
   it (×, backdrop, Escape) is an event: `on(dialog).close(e -> …)`.
5. **One instance per tab.** The instance id travels in the URL (`?_v=…`),
   so a reload keeps the state and two tabs never share one — or, with the
   state in the client, the tab holds the instance itself.

## API

| Call | What it does |
|---|---|
| `on(node).click(h)` / `.change(h)` / `.input(h)` / `.dblClick(h)` / `.hover(h)` / `.leave(h)` | Binds a listener, returns the node. Two events on one node: call `on()` twice. |
| `onRow(action).click(h)` | For a table row action; the handler gets the row through `e.rowId()`. |
| `on(table).page(h)` | For a paginated table; `e.intValue("page", 1)` is the target page. |
| `on(table).sort(h)` | For a table with sortable columns; `e.sortColumn()` and `e.sortDirection()` are what the header asks for. |
| `on(upload).upload(h)` | For a `UiUpload` or a `FILE` field; files arrive as `e.attachments()`. |
| `on(dialog).close(h)` | The user closed a `UiDialog`; without a close listener the dialog stays open. |
| `on(drawer).close(h)` / `.stateChange(h)`, `on(drawerGroup).activeChange(h)` | Drawer events; `e.value("state")` is the new state, `e.value("drawer")` the drawer brought to the front. |
| `on(node).payload("form-id").click(h)` | Sends another node's form values instead of the enclosing form's. |
| `dialog(UiDialog)` | In `render`: this dialog is open. |
| `title(String)` | In `render`: the browser title. |
| `subscribe(topic)` | In `render`: this page refreshes when `publish(topic)` is called, see [Push](#push). |
| `toast(...)`, `navigate(url)`, `navigate(OtherView.class[, params])` | In a handler: feedback and leaving the view. |
| `context()` | The instance's id, route and address, and `request()` — the call being answered, for a cookie or a host value. |
| `child(name, state, component)` | In `render`: renders a `SuiComponent` here, returns its tree. |
| `form(id, binding, formState)` | In `render`: a `UiForm` with the fields of a `FormBinding`, see [Forms](#forms). |
| `table(id, binding, tableState, source)` | In `render`: a `UiTable` from a `TableBinding` and a data source, see [Tables](#tables). |
| `id("save")` | The page-wide id for a local one; in a component `"editor.save"`. |

`UiEvent` carries `nodeId()`, `event()`, `rowId()`, the harvested form as
`payload()` with `value(name)`, `intValue(name, fallback)`, `boolValue(name)`,
`values(name)`, plus `attachments()` (`UiUploadedFile`s) and `principal()`.

## Components

A private method in the view is enough for a part of one page. When a part
has state and listeners of its own and is used in several views, or several
times on one page, make it a `SuiComponent<S>`: the same `render(state)`,
`on`, `onRow`, `dialog`, `toast`, `navigate` and `context()` as a view.

```java
public class ProductEditor extends SuiComponent<ProductEditor.State> {
    public static class State { Map<String, String> draft = new LinkedHashMap<>(); String error; }
    private Runnable finished = () -> {};
    public ProductEditor onFinished(Runnable listener) { this.finished = listener; return this; }

    @Override protected UiNode render(State s) {
        return UiForm.of(id("form"), null)
            .field(UiField.text(id("name"), "Name", s.draft.get("name")).asEditable())
            .action(on(UiAction.primary(id("save"), "Save")).click(e -> {
                s.draft.put("name", e.value("name"));        // the local name
                finished.run();
            }));
    }
}

// in the view: `ProductEditor.State editor` is a field of the view's State
if (s.editor != null) page.child(child("editor", s.editor, new ProductEditor().onFinished(() -> s.editor = null)));
// a list: one per item, named after the data
s.lines.forEach((id, line) -> list.child(child("line-" + id, line, new LineEditor())));
```

- **State** is a field of the parent's state, so the page keeps one JSON
  tree and nothing else changes. The parent creates it and drops it to
  remove the component; a `null` state is an error.
- **Ids.** `child` gives the component a namespace; `id("save")` inside it is
  `editor.save`, one level deeper `editor.line-7.save`. Every id in a
  component goes through `id(...)` — nodes, fields, dialogs, `payload(...)`;
  binding an id that does not is refused. Child names are letters, digits,
  `-` and `_`, unique within their parent.
- **Form values.** A field's id is also its form name, so it is namespaced
  too, and two instances never mix their values; the component's handlers
  read them by the local name, `e.value("name")`.
- **Upwards**, a component calls plain callbacks the parent set while
  building it — it is made fresh in every render. A callback that changes the
  parent's state shows in the same patch.

## Forms

Declare a form's fields once — name, label, kind, how to read the value from
an object, rules — and let a `FormBinding` render them, read and convert a
submit, check it and keep what the user typed:

```java
static final FormField<Product, String> NAME = FormField.text("name", "Name", Product::name).required();
static final FormField<Product, BigDecimal> PRICE = FormField.decimal("price", "Price", Product::price)
        .required().min(BigDecimal.ZERO, "Price must be ≥ 0.");
static final FormBinding<Product> PRODUCT_FORM = FormBinding.of(NAME, PRICE);

public static class State { UUID productId; FormState form; }   // opened with form = PRODUCT_FORM.stateOf(product)

@Override protected UiNode render(State s) {
    return form("form", PRODUCT_FORM, s.form)
        .action(on(UiAction.primary(id("save"), "Save")).click(e -> PRODUCT_FORM.submit(e, s.form)
            .ifPresent(v -> products.save(product.with(v.get(NAME), v.get(PRICE))))));
}
```

- **`FormState`** is what lives in your state: the input as sent, per field
  name, and the messages — `{"input":{"price":"abc"},"errors":{"price":"Enter a number."}}`.
  A value that could not be read stays in the field as typed.
- **`submit(e, state)`** reads the fields by their local names (so it works
  in a component as in a view), converts, runs the rules and then the
  cross-field rules (`binding.check(...)`). Valid: messages cleared, the
  values returned. Otherwise: messages in the state, an empty result. For
  what only you can tell afterwards, put a message yourself:
  `s.form.fieldError(SKU, "Already taken.")` or `s.form.formError(...)`;
  `s.form.input(FIELD, value)` pre-fills one field. The string variants by
  name stay for adapters. A parent reads a child component's form with
  `e.child("address")`.
- **`submit` never writes the object.** `v.get(FIELD)` hands out typed values;
  build a record from them or call a bean's setters — or let the binding
  write, see *Two-way binding*.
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

A `TableBinding` declares a table once — the columns with name, label, how to
read the cell, whether it sorts, and the row id — and renders it from a data
source that is asked for **exactly the rows on screen**, with pagination or a
"Load more" button, sorting bound, and rows edited in place:

```java
static final TableBinding<Product> PRODUCT_TABLE = TableBinding.of(p -> p.id().toString(),
        TableColumn.of("sku", "SKU", Product::sku).sortable(),
        TableColumn.editable(ProductEditor.NAME).sortable(),           // a FormField: edited in the row
        TableColumn.editable(ProductEditor.PRICE).sortable(),
        TableColumn.of("active", "Active", Product::active).format(a -> a ? "yes" : "no"))
    .pageSize(8).loadMore();                                           // or pages: leave loadMore() out

public static class State { String query = ""; TableState table = new TableState(); }

@Override protected UiNode render(State s) {
    BoundTable products = table("products", PRODUCT_TABLE, s.table, (offset, limit, sort) ->
            new TableDataSource.Page<>(repo.find(s.query, sort, offset, limit), repo.count(s.query)))
        .onRowSave((rowId, v) -> repo.rename(rowId, v.get(ProductEditor.NAME), v.get(ProductEditor.PRICE)));
    products.table().setTitle("Products (" + products.total() + ")");
    products.table().rowAction(onRow(UiAction.danger("delete", "Delete")).click(e -> repo.delete(e.rowId())));
    return UiStack.of("page").child(products.node());
}
```

- **`TableState`** is what lives in your state: page, sort, and the row being
  edited with its `FormState` — `{"page":2,"sortColumn":"price","sortDirection":"DESC"}`.
  Never the rows. After a search, `s.table.page(1).stopEditing()`.
- **The source** gets `offset`, `limit` and a `TableSort` (`null` while
  unsorted; `sort.column()` is a column's name, `sort.descending()`) and
  returns the items and the total. It is asked once per render — an event
  renders twice (once with the old state to bind the listeners, once after
  the handler), so twice per event.
- **Sorting** — a click on a sortable header sends the column and the next
  direction (the header flips the sorted one), the state goes back to page 1,
  and the table shows the marker. Hand-built tables use `on(table).sort(...)`.
- **Pages or "Load more"** — with pages, `paginate` and `on(table).page` are
  done for you (no footer while everything fits one page). With `loadMore()`
  a button below the table asks for one page more each time; the source is
  asked for everything loaded so far, and the patch only `APPEND`s the new
  rows. Place `node()` — the table and the button — rather than `table()`.
- **Your own additions** go onto `table()`: actions, row actions with
  `onRow`, a selection mode, `maxHeight`. Several tables on a page need
  different ids; in a component they are namespaced like everything else.
  Row ids are page-wide too: two tables showing the same items need
  different row ids.
- **Editing in the row** — a column made with `TableColumn.editable(field)`
  adds an *Edit* button to every row. It turns that row's editable cells
  into the fields — same kinds, rules, conversion and messages as a
  `FormBinding` — with *Save* and *Cancel*. Errors show under the field in
  the cell and the input stays; a valid save calls `onRowSave(rowId, values)`
  and the row leaves edit mode, unless the handler put a message into
  `s.table.rowForm()` (`fieldError(NAME, "Taken.")`). `editWith(FORM)`
  applies the form's cross-field rules and validator to a row; a rule
  reading a field the row does not edit is skipped there. *Cancel* restores
  the row. One row at a time: *Edit* on another row drops what was typed in
  the first, and so do sorting and paging. Entering and leaving edit mode is
  a `MERGE` of that row only. Several rows at once would need one `FormState`
  per row id and field ids that carry the row.
- **Without JavaScript** sorting, paging and *Load more* work (links and
  one-button forms). Editing in the row needs the SPA: a `<form>` cannot span
  the cells of a table row, so a no-JS *Save* would post nothing. Use a
  binding without editable columns there, as the demo does.

## Push

A change made elsewhere — another user saves a product, a job finishes —
reaches the open pages that show it, without a click. The view says what it
is interested in; the rest of the application says what changed:

```java
protected UiNode render(State s) {
    subscribe("products");                 // in render, like dialog(...): declared again every render
    subscribe("order-" + s.orderId);       // a topic is a plain string, matched exactly
    …
}

// anywhere in the application, on any thread; returns at once
views.publish("products");                 // views: the SuiViewEndpoint
```

**Notify, then fetch.** A publish renders nothing. It tells each subscribed
page "refresh" over the page's push stream (an SSE `trigger` event), and the
page fires its built-in refresh event (`POST <base>/{instance}/sui-page/refresh`)
like a click: through the client's trigger queue, with the packet when the
client keeps the state. The engine renders, runs no handler, renders again,
diffs and answers with the patch — empty when nothing the page shows changed.
One mechanism for both state locations, no race with a click, and the
version check stays meaningful; the price is one round trip per push.
`render` shows the new truth because it reads the data; there is no `onPush`
handler — a handler per topic would clash when a component that subscribes
is placed twice, and the render already sees the change.

**The stream.** A page whose render subscribes to anything names one push
stream in `UiPage.activeStreams` (channel `sui-push-<page id>`); the SPA opens
it, a server-rendered page hands it over in `#sui-active-streams`. One
connection per open page with subscriptions; a heartbeat every 20 s keeps it
and finds a page that has gone. When a later render declares other topics,
the open stream follows on the server; a page that subscribes for the first
time is answered with the whole page, since only a page opens a stream.
Publishes a page has been told about but not yet refreshed for are one more
refresh, not one per publish. A stream that breaks (sleep, network) is opened
again by the next page the client applies — a navigation or a reload; the
core client does not retry one on its own.

**Trust.** The stream is served to the page's owner only, and only for the
topics the page's render declared. On the server the address names the
instance, and the topics come from rendering its stored state on connect. In
the client the address carries a token signed with the packet's key —
`p1.<body>.<signature>`: page id, owner tag, issue time, topics; nothing is
stored.

**What a refresh diffs against.** On the server: the page stored with the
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
`publish(topic)` and `subscribe(listener)`. The shipped `InMemoryPushBus`
reaches the pages connected to this node only; a cluster passes a bus over
something all nodes share (`new SuiViewEndpoint(settings, store, bus, mapper)`).

No push without JavaScript, and no polling fallback. The JavaFX client fires
the trigger too, but does not send a client-kept packet.

## Configuration

`SuiViewSettings`, passed to `new SuiViewEndpoint(settings, store, mapper)`:

```java
SuiViewSettings.defaults()               // the values below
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
of the page the client got, and the state; HMAC-SHA256 over the rest, both
base64url. Render #1 of the incoming state is the old page; when its hash
differs from the packet's (the data moved on), the answer is the whole page.

Limits: the packet is capped at `maxClientStateBytes` (4096 encoded, inside
Tomcat's 8 KB header limit) and a bigger state fails naming the view; it is
signed, not encrypted — put nothing secret in the state; a reload starts from
`initialState`; a push answers with the whole page (see [Push](#push)); it needs the browser SPA (a no-JS form post finds its
page expired, the JavaFX client does not send the packet). Without a key the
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

var store = new PostgresViewStateStore(dataSource);   // the application's pool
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
tab got next to the state — a table view can mean tens of kilobytes per tab.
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
against the fresh state, and only a second loss is reported to the client.
Instances are bound to their owner (the principal, or a random token kept in
the `UiSession` for anonymous users) and cannot be reached by anyone else.

## What is not in this version

- The JavaFX client does not apply patches to list items or table rows yet
  (they are not in its id index); the browser client does.
- A bound table loads more with a button, not on scroll: the core client
  has no scroll trigger for a table yet.
- A form with several buttons submits to its first action's URL on the no-JS
  path; that is the core's SSR form rendering, not this module's.

See `demo/mc-sui-stateful-demo` for the shop's product admin as views, and
`doc/concept.md` for where this sits next to Vaadin Flow.
