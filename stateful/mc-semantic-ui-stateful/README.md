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
   `dialog(...)`; the diff opens or closes it on the client.
5. **One instance per tab.** The instance id travels in the URL (`?_v=…`),
   so a reload keeps the state and two tabs never share one — or, with the
   state in the client, the tab holds the instance itself.

## API

| Call | What it does |
|---|---|
| `on(node).click(h)` / `.change(h)` / `.input(h)` / `.dblClick(h)` / `.hover(h)` / `.leave(h)` | Binds a listener, returns the node. Two events on one node: call `on()` twice. |
| `onRow(action).click(h)` | For a table row action; the handler gets the row through `e.rowId()`. |
| `on(table).page(h)` | For a paginated table; `e.intValue("page", 1)` is the target page. |
| `on(upload).upload(h)` | For a `UiUpload` or a `FILE` field; files arrive as `e.attachments()`. |
| `on(drawer).close(h)` / `.stateChange(h)`, `on(drawerGroup).activeChange(h)` | Drawer events; `e.value("state")` is the new state, `e.value("drawer")` the drawer brought to the front. |
| `on(node).payload("form-id").click(h)` | Sends another node's form values instead of the enclosing form's. |
| `dialog(UiDialog)` | In `render`: this dialog is open. |
| `title(String)` | In `render`: the browser title. |
| `toast(...)`, `navigate(url)`, `navigate(OtherView.class[, params])` | In a handler: feedback and leaving the view. |
| `context()` | The instance's id, route and address, and `request()` — the call being answered, for a cookie or a host value. |
| `child(name, state, component)` | In `render`: renders a `SuiComponent` here, returns its tree. |
| `form(id, binding, formState)` | In `render`: a `UiForm` with the fields of a `FormBinding`, see [Forms](#forms). |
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
  `s.form.fieldError("sku", "Already taken.")` or `s.form.formError(...)`.
- **The object is never written.** `v.get(FIELD)` hands out typed values;
  build a record from them or call a bean's setters.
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

No thread is started: idle instances are swept on the next call once the
reap interval has passed.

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
`initialState`; no push; it needs the browser SPA (a no-JS form post finds its
page expired, the JavaFX client does not send the packet). Without a key the
endpoint is not built. A forged packet is answered like an expired instance
and logged once at WARN, without its content.

## Clustering

`ViewStateStore` is the SPI: `load`, `insert`, `update` (compare-and-set on a
version), `delete`, `expireIdle`, `trimOwner`. The in-memory implementation
ships; a shared one (JDBC, Redis) makes every node able to serve every event,
and the version check catches the rare race — the event is applied once more
against the fresh state, and only a second loss is reported to the client.
Instances are bound to their owner (the principal, or a random token kept in
the `UiSession` for anonymous users) and cannot be reached by anyone else.

## What is not in this version

- No persistent store yet — the JDBC store is next.
- No server-initiated push; a change made elsewhere shows on the next event.
- The JavaFX client does not apply patches to list items or table rows yet
  (they are not in its id index); the browser client does.
- Sorting a table by column has no binder yet (`pagination` has).
- A form with several buttons submits to its first action's URL on the no-JS
  path; that is the core's SSR form rendering, not this module's.

See `demo/mc-sui-stateful-demo` for the shop's product admin as views, and
`doc/concept.md` for where this sits next to Vaadin Flow.
