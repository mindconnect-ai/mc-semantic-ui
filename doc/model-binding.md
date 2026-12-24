# semantic-ui — Model Binding (proposal)

> Design proposal, **not implemented**. Companion to
> [`concept.md`](concept.md) (the *why* of the `UiNode` tree) and
> [`ssr.md`](ssr.md) (how the tree becomes HTML).

## Motivation

Today a value reaches the screen inside the tree: the server writes
`"value": "Meier"` into a field node, and when the value changes it sends
the node again, or a `MERGE` for it. That costs two things:

- **Every dependency is a round trip.** A label that mirrors a field, a
  button that is enabled once a checkbox is ticked — the server has to be
  asked, although the browser already holds everything needed.
- **Data travels dressed as UI.** A changed number is sent as a patch
  against a node id, once per place it is shown; a new table row is sent
  as rendered nodes rather than as the six values it consists of.

Model binding separates the two: the tree says *where* a value is shown,
a JSON model holds the value, and from then on mostly the model travels.
The idea is the one behind SAP UI5's `JSONModel` and A2UI's
`updateDataModel`; this document fits it to what semantic-ui already has.

Goals, in order: **local reactivity** without a round trip, **less
traffic**, and no loss of what exists — SSR without JavaScript, identical
markup from both renderers, the JavaFX client.

## The idea in one sentence

Binding is a **step before rendering**:

```
resolve(template tree, model)  →  concrete UiNode tree  →  renderer
```

The renderers — TypeScript, Handlebars, JavaFX — never see a binding. They
draw the same concrete tree they draw today, so "SSR and SPA produce
identical markup" holds without touching a single template.

## What a bound tree looks like

```json
{
  "model": {
    "customer": { "name": "Meier" },
    "lines": [
      { "id": "k7", "article": "Bolt", "qty": 2, "price": 9.90, "sum": 19.80 },
      { "id": "m2", "article": "Nut",  "qty": 5, "price": 4.98, "sum": 24.90 }
    ],
    "total": 44.70,
    "canSubmit": true
  },
  "root": {
    "type": "stack", "id": "order",
    "children": [
      { "type": "text", "id": "greeting", "bind": { "text": "/customer/name" } },
      { "type": "stack", "id": "lines",
        "each": { "children": { "path": "/lines", "key": "id", "template": {
          "type": "stack", "id": "line", "direction": "HORIZONTAL",
          "children": [
            { "type": "text",  "id": "article", "bind": { "text": "article" } },
            { "type": "field", "id": "qty",     "bind": { "value": "qty" } },
            { "type": "text",  "id": "sum",     "bind": { "text": "sum" } }
          ]
        } } } },
      { "type": "text",   "id": "total",  "bind": { "text": "/total" } },
      { "type": "action", "id": "submit", "label": "Order",
        "bind": { "enabled": "/canSubmit" } }
    ]
  }
}
```

### `bind` — attribute to path

`bind` is a map on any node: **the node's own JSON field name → a path
into the model**. The keys are the same names a `MERGE` uses, which is
the point — a changed model value *is* a merge of that attribute.

- The field types in `model.ts` and the Java classes stay as they are. An
  `enabled: boolean` does not have to accept a placeholder string.
- Like `TreeDiff`, the resolver works on the JSON shape and needs no code
  per node type; extension types are bindable the day they are written.
- An attribute given both literally and in `bind`: the binding wins, the
  literal is what shows while the model has no value at that path.

### Paths

Paths are JSON Pointers (RFC 6901): `/customer/name`, `/lines/0/qty`.
A path that does not start with `/` is **relative** to the current `each`
item — the one deviation from the RFC, taken from A2UI.

### `each` — repetition

`each` is the counterpart of `bind` for child lists: **the node's own
list property → `{ path, key, template }`**. The property is filled with
one copy of the template per array element — a stack's `children`, a
table's `rows`, a list's `items`, a kanban's lanes. Naming the property
keeps the resolver free of per-type knowledge, as `bind` is.

Inside a copy, relative paths resolve against the element
(`qty` → `/lines/0/qty`); the empty path `""` is the element itself;
absolute paths still reach the root.

`key` names the element field that identifies it. Ids in a copy get the
suffix the table's `cellTemplate` already uses — `qty__k7`, `sum__k7` —
so an element keeps its DOM nodes when the array is reordered or one is
inserted before it. Without `key` the index is the suffix.

The template's own root follows the same rule (`line__k7`) unless it
binds `id` itself — which a table row does, see below.

### What is deliberately missing

- **No `if`.** Hiding and showing is a binding. `display` itself is not a
  boolean (`"HIDDEN"`, `"BLANK"` or absent), so `bind` knows one
  pseudo-attribute, `visible`: a truthy value leaves `display` absent, a
  falsy one sets `"HIDDEN"`. A path may be negated with a leading `!` —
  `"visible": "!/ui/loading"` — the single operator in the design, and
  one that cannot be implemented two different ways.
- **No expression language.** `sum` and `total` above are model values
  the server computes. Anything evaluated client-side would have to be
  implemented identically in TypeScript and Java and kept that way.
  If local logic proves necessary, the way in is A2UI's: a small set of
  *named* functions (`required`, `not`, `and`) referenced by name —
  never code on the wire.

## Tables and lists

Both are `each` on their own list property; neither needs anything new.

### Table

A row already carries its values as `data`, and a column already picks
one by `dataKey`. So a row binds **once**, to the element as a whole:

```json
{ "type": "table", "id": "products",
  "columns": [
    { "type": "column", "id": "c-name",  "label": "Name",  "dataKey": "name" },
    { "type": "column", "id": "c-price", "label": "Price", "dataKey": "price",
      "cellTemplate": { "type": "field", "id": "price", "fieldType": "CURRENCY",
                        "editable": true, "bind": { "value": "price" } } }
  ],
  "each": { "rows": { "path": "/products", "key": "id",
    "template": { "type": "row", "bind": { "id": "id", "data": "" } } } },
  "bind": { "selectedRowId": "/ui/selected",
            "sortColumn": "/ui/sort/column", "sortDirection": "/ui/sort/direction",
            "pagination": "/ui/page" } }
```

- **`"data": ""`** binds the row's data map to the array element. A
  change anywhere in the element (`/products/3/name`) is one `MERGE` of
  that row's `data`; the row is redrawn, the table is not.
- **`"id": "id"`** makes the row id the element's key rather than
  `row__k7`, so `selectedRowId`, row actions and the `{id}` substitution
  in triggers mean what they mean today.
- **Editable cells** are a column's `cellTemplate` with a relative
  binding. The template is cloned per row as it is now; its bindings
  resolve in that row's scope, so the field writes `/products/3/price`.
- **Table state is bindable like any attribute.** `selectedRowId` is
  two-way: clicking a row writes `/ui/selected`. Sort and pagination
  bound to the model let a watcher (browser) or a handler (server) load
  the next page by writing `/products` and `/ui/page`.
- **Rows come and go as array upserts.** `/products/8` appended is an
  `APPEND` into the table's rows — one of the places `TreeDiff` already
  knows the client appends correctly.

The model holds the rows the table shows, not the whole database table:
paging and "load more" stay requests, they just answer with data.

### List

```json
{ "type": "list", "id": "customers",
  "each": { "items": { "path": "/customers", "key": "id",
    "template": { "type": "item", "id": "c",
                  "bind": { "label": "name", "description": "city" },
                  "onClick": { "behavior": "INVOKE", "handler": "customer.open", "url": "{id}" } } } } }
```

A list item has no `data` map, so its attributes are bound one by one.
String fields of a template may use `{key}` placeholders for the element,
as `cellTemplate` does — that is how the trigger above learns which item
was clicked.

### Master and detail

A detail pane wants "the element whose id is `/ui/selected`". A path
cannot say that: pointers address by index, and a lookup by key would be
a second path language. Instead the selection is copied — a watcher on
`/ui/selected` (browser) or the handler (server) writes the chosen
element to `/ui/current`, and the pane binds to `/ui/current/...`.

## Protocol

Two additions to what exists:

- `UiPage` gets `model` next to `root`.
- `UiPatch` gets `model`: a list of **upserts**, `{ "path": …, "value": … }`.
  A missing `value` removes the key. `patches` (structure) and `model`
  (data) can travel in one response. The **model is applied first**: a
  node that arrives in the same response is then resolved against the new
  values and drawn once, instead of drawn empty and merged.
- A node inside `patches` is a *template* node — it may carry `bind` and
  `each`. The client resolves it against the current model before
  rendering, drops the index entries of whatever it replaces and adds
  its own.

Upsert-at-a-path rather than JSON Patch (RFC 6902): one operation instead
of six, nothing whose meaning depends on the order of the operations
before it, and it is all the examples below need.

From client to server, an event carries the paths the user changed since
the last answer, in the same shape:

```json
{ "model": [ { "path": "/lines/0/qty", "value": 3 } ] }
```

## The client

The bus keeps three things per page: the **template tree**, the **model**
and a **dependency index** built while resolving — path → the
`(node id, attribute)` pairs bound to it, plus the `each` regions bound
to an array path.

**A model value changes** (an upsert from the server, or a local write):

1. Write the value into the model.
2. Look the path up in the index. For every `(id, attribute)` found,
   build a `MERGE` operation.
3. Hand them to the existing `applyPatch`.

Step 3 is why focus, caret and the enhancers behave exactly as they do
for a server patch today: it *is* that code path.

**Two-way.** A node whose `bind` names its value attribute writes back:
on `input`/`change` the bus puts the new value into the model, marks the
path **dirty** and runs the steps above for every *other* node bound to
that path. No request is made. The dirty paths ride along with the next
trigger the user fires and are cleared when its answer arrives.

**An array changes** — an upsert at or above an `each` path that alters
which elements exist. The region is resolved again and applied:
first as a `REPLACE` of the container, later by matching the keyed ids
against what is on screen (`APPEND`, `REMOVE`, per-row `MERGE`) — the
rules of `TreeDiff`, on the client.

### Is a diff of the model computed in the browser?

**No — in neither direction.**

- *Incoming:* the server sends upserts; they already say what changed.
  The index turns each into merges by lookup, not by comparison.
- *Outgoing:* the dirty set is a write log. The bus knows what the user
  changed because it performed the writes; comparing against a snapshot
  of the last server state would cost a second copy of the model to find
  out the same thing.

The only comparing the browser ever does is in the array case above, and
that compares *resolved UI nodes by id*, not model data.

The one model diff in the design is on the **server**, see below.

## Worked example: a model update in the backend

The order page from above is on screen. The user changes the quantity of
"Bolt" from 2 to 3 and leaves the field.

**1. In the browser, at once.** `qty__k7` is bound two-way to
`/lines/0/qty`. The bus writes `3` into the model and marks the path
dirty. Anything else bound to that path would update now; here nothing
is. `sum` and `total` are the server's to compute, so the field carries
an ordinary `onChange` trigger.

**2. The request.**

```json
POST /view/order/events
{ "event": "change", "nodeId": "qty__k7",
  "model": [ { "path": "/lines/0/qty", "value": 3 } ] }
```

**3. In the backend.** As a stateful view, the handler is plain Java on
the model; nothing in it knows about paths or patches:

```java
on(qtyField).change(e -> {
    model.lines.forEach(l -> l.sum = l.price.multiply(BigDecimal.valueOf(l.qty)));
    model.total = model.lines.stream().map(l -> l.sum).reduce(ZERO, BigDecimal::add);
    model.canSubmit = model.total.signum() > 0;
});
```

Around the handler the engine does what it does today, one level lower:

1. Load the model, serialise it → *before*.
2. Apply the client's upserts to it (after checking each path is one a
   two-way binding on this page may write — see Security).
3. Run the handler.
4. Serialise again → *after*. **Diff *before* against *after*** and emit
   upserts. Paths the client just sent are left out unless the handler
   changed them again — the browser already has those values.
5. Render the template and run the existing `TreeDiff` against the
   previous template. Usually it is empty: the structure did not change.

**4. The response.**

```json
{ "model": [
    { "path": "/lines/0/sum", "value": 29.70 },
    { "path": "/total",       "value": 54.60 }
] }
```

**5. Back in the browser.** Two index lookups, two merges —
`sum__k7.text` and `total.text` — through `applyPatch`. `canSubmit` was
true and still is, so it was never sent.

### The model diff on the server

The diff runs on two JSON documents, with rules as plain as `TreeDiff`'s:

- **Object:** recurse per key; a key gone is an upsert without `value`.
- **Scalar:** differs → upsert.
- **Array, same length:** recurse per index.
- **Array, grown at the end:** upsert each new index (`/lines/2`).
- **Array, anything else** (shrunk, reordered, inserted in the middle):
  upsert the whole array at its own path.

### Adding a line

The handler does `model.lines.add(new Line("p9", "Washer", 10, …))` and
recomputes the total. The diff yields:

```json
{ "model": [
    { "path": "/lines/2", "value": { "id": "p9", "article": "Washer", "qty": 10, "price": 0.30, "sum": 3.00 } },
    { "path": "/total",   "value": 57.60 }
] }
```

`/lines/2` lies under the `each` region of `lines`, so the client resolves
the template for the new element and appends it. Five values travelled
instead of a rendered row.

### Without the stateful module

A plain endpoint has no *before* to diff against; it states the upserts
itself, the way it states structural operations today:

```java
return UiPatch.of()
        .model("/lines/0/sum", line.sum())
        .model("/total", order.total());
```

## Who owns what

Binding is a feature of the **core**, not of the stateful module:

| Layer | Contributes |
|---|---|
| core, TypeScript | resolver, model store, dependency index, two-way writes — all of binding in the browser |
| core, Java | the same resolver for SSR and JavaFX; `UiPage.model`, `UiPatch.model` |
| stateful | one convenience: the model diff around a handler, so a view never states an upsert |

A model value can therefore change from three places, and the client
treats all three alike: the user (two-way), a server response (upserts),
and the application's own JavaScript.

## A purely browser-based application

The bus already runs without a backend: a trigger with
`behavior: "INVOKE"` calls a function registered with
`registerClientHandler`, which returns a `UiPage` or `UiPatch`
(see `demo/mc-sui-shop-client-demo`). Binding adds the model to that
picture as a small store on the bus:

```ts
bus.model.get("/lines")            // read, plain JSON
bus.model.set("/total", 54.6)      // write — the same path an upsert takes
bus.model.watch("/lines", fn)      // called after any write at or below the path
```

The order page from above, with no server at all:

```js
bus.applyPage({
    model: { name: "", accepted: false, total: 44.70, lines: [
        { id: "k7", article: "Bolt", qty: 2, price: 9.90, sum: 19.80 },
        { id: "m2", article: "Nut",  qty: 5, price: 4.98, sum: 24.90 } ] },
    root: { type: "stack", id: "order", children: [
        { type: "field", id: "name", label: "Name", bind: { value: "/name" } },
        { type: "text",  id: "greeting", bind: { text: "/name" } },
        { type: "stack", id: "lines", each: { children: { path: "/lines", key: "id",
          template: { type: "stack", id: "line", direction: "HORIZONTAL", children: [
              { type: "text",  id: "article", bind: { text: "article" } },
              { type: "field", id: "qty", bind: { value: "qty" } },
              { type: "text",  id: "sum", bind: { text: "sum" } } ] } } } },
        { type: "text",   id: "total", bind: { text: "/total" } },
        { type: "field",  id: "accepted", label: "Terms accepted", bind: { value: "/accepted" } },
        { type: "action", id: "submit", label: "Order", bind: { enabled: "/accepted" },
          onClick: { behavior: "INVOKE", handler: "order.submit" } } ] }
});

// Derived values: ordinary JavaScript, run whenever a line changes.
bus.model.watch("/lines", (model) => {
    const lines = model.get("/lines");
    lines.forEach((l, i) => model.set(`/lines/${i}/sum`, l.qty * l.price));
    model.set("/total", lines.reduce((t, l) => t + l.qty * l.price, 0));
});

bus.registerClientHandler("order.submit", async (ctx) => {
    await fetch("/api/orders", { method: "POST", body: JSON.stringify(ctx.model.get("/")) });
    return { toasts: [{ level: "success", text: "Ordered." }] };
});
```

What this shows:

- **No trigger on the quantity field.** Typing writes `/lines/0/qty`;
  the watcher recomputes; `sum__k7` and `total` follow. The application
  never names a node id and never builds a patch.
- **A watcher is the browser application's computed value.** It is
  JavaScript in the page, not something in the tree, so the rule against
  an expression language is untouched: nothing has to be evaluated twice
  in two languages. A `set` that does not change the value notifies
  nobody, which is what ends the loop of a watcher writing below its own
  path.
- **The model is the application's data.** Talking to a REST API is
  `model.get("/")` out and `model.set("/", json)` in; there is no form
  to read back and no tree to rebuild.
The same page can later move behind a server — drop the watcher, give
the field an `onChange` trigger — without the tree changing.

### UI in the browser, model from a REST backend

The middle case: the tree is a literal in the page (or a static JSON
file), and the data comes from an ordinary REST API that knows nothing
of semantic-ui. The backend sends and receives plain resources; binding
is the only glue.

Keep what the server owns and what the page owns apart in the model, so
loading one never wipes the other:

```js
bus.applyPage({
    model: { data: {}, ui: { loading: true, errors: {} } },
    root:  { /* bindings to /data/... and /ui/... */ }
});

const url = "/api/orders/42";

// Load: the page is on screen already; the values arrive.
bus.model.set("/data", await (await fetch(url)).json());
bus.model.set("/ui/loading", false);

// Save: send what the user changed, take back what the server made of it.
bus.registerClientHandler("order.save", async (ctx) => {
    const res = await fetch(url, {
        method: "PATCH",
        headers: { "Content-Type": "application/merge-patch+json" },
        body: JSON.stringify(ctx.model.changes("/data").asMergePatch())
    });
    if (res.status === 422) { ctx.model.set("/ui/errors", await res.json()); return; }
    ctx.model.set("/data", await res.json());
    ctx.model.set("/ui/errors", {});
    ctx.model.commit("/data");            // forget the dirty paths
});
```

- **Dirty tracking earns its keep here.** `changes()` is the write log
  from the two-way bindings; as a JSON Merge Patch (RFC 7396) it is what
  a REST `PATCH` expects. A backend that only takes `PUT` gets
  `model.get("/data")` instead.
- **This is the one place the browser compares model values.** A REST
  backend answers with the whole resource, not with upserts. `set` on a
  subtree walks the paths *bound* below it and merges only those whose
  value differs — so after a save, the recomputed `sum` and `total`
  update and nothing else is touched. It is a comparison per bound path,
  not a general diff of two documents, and an array whose elements
  changed goes the keyed way described under "An array changes".
- **Computed values can sit on either side.** Let the server compute and
  return them (save on `change`, as above), or compute them in a watcher
  for instant feedback and let the server's answer overwrite them.
- **Errors and loading state are model too.** A field's `validationError` bound to
  `/ui/errors/name`, a spinner's `visible` bound to `/ui/loading`.

## The server side of rendering

- **Resolver, twice.** One in Java, one in TypeScript, both in the core;
  JavaFX uses the Java one. They are held together by shared fixtures —
  template + model → expected tree as JSON files both test suites read —
  in the spirit of `SuiServerRendererTest`.
- **SSR.** `SuiServerRenderer` resolves, then renders; the Handlebars
  templates are untouched.
- **No JavaScript.** A form posts field values by name as it does now.
  The server holds the template, so it maps each field to its bound path
  and proceeds from step 2 of the example. Binding degrades to exactly
  today's behaviour.
- **Hydration.** An SSR page that is to go live embeds the *template and
  model* in its `<script type="application/json">` instead of the
  resolved tree, so the bus can build its index without a request.
- **Editor.** `bind`, `each`, `key` become properties in `NodeRegistry`;
  the preview resolves against a sample model.

## Security

The model is readable and writable in the browser.

- Only put in it what this user may see — including fields no node shows.
- The server accepts a client upsert only for a path that a two-way
  binding on *this* page binds, and validates the value as it validates
  form input today. `canSubmit` and `total` are never written from
  outside.

## Open questions

- **Formatting.** `29.7` is not `29,70 €`. Either the server puts display
  strings into the model next to the raw values, or a binding names a
  format (`{ "text": { "path": "sum", "format": "currency" } }`), which
  again must match in two languages. Start with the former.
- **Writes during a request.** The user types into a field while a
  response is in flight that carries a value for the same path. Proposal:
  a path dirtied after the request left keeps its local value.
- **Dirty paths into a replaced array.** Index paths go stale when the
  server replaces the array. Proposal: re-anchor by `key`, drop what
  cannot be found.
- **Validation messages.** Probably part of the model
  (`/$errors/lines/0/qty`) with the field's `validationError` attribute bound to
  it — to be checked against `FormBinding`'s kept-input behaviour.
- **Stateful authoring API.** How a view declares a binding without
  writing path strings — likely from the `FormField` names and
  `ModelPaths`, which already finds an object's path by identity.

## Suggested order of work

1. Resolver in Java + TS with shared fixtures; `bind` only, one-way,
   whole model in `UiPage`. Nothing dynamic yet — proves the markup stays
   identical.
2. `UiPatch.model` upserts and the client index → merges.
3. Two-way writes and the dirty set.
4. `each` with `key`; container `REPLACE` first, keyed updates after.
5. Stateful: the model diff around the handler.
6. Editor support.
