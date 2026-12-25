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
From UI5 come the binding context, messages addressed by path, pending
changes and sorting and filtering on the list binding.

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
A path that does not start with `/` is **relative** to the current scope
— the `each` item or the `context` around it — the one deviation from the
RFC, taken from A2UI.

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

### `context` — one element for a subtree

`each` gives every copy a scope. `context` gives a scope to a single
subtree — UI5's element binding:

```json
{ "type": "form", "id": "address", "context": "/customer/address", "fields": [
    { "type": "field", "id": "street", "label": "Street", "bind": { "value": "street" } },
    { "type": "field", "id": "city",   "label": "City",   "bind": { "value": "city" } } ] }
```

Relative paths below the node resolve against it: `street` is
`/customer/address/street`. A `context` inside another, or inside an
`each` copy, may itself be relative.

The context may also be **read from the model**:

```json
"context": { "from": "/ui/selectedPath" }
```

The value at `/ui/selectedPath` is itself a path — `"/products/1"` — and
when it changes, the subtree is resolved again against the new element.
While it is empty the subtree has no scope: bound attributes fall back to
their literals, and the node is normally hidden with
`"visible": "/ui/selectedPath"`. This is what makes master–detail work
without a second path language; see "Master and detail".

### Sorting and filtering a repetition

An `each` entry may order and narrow its copies without touching the
array, as a UI5 list binding does with `Sorter` and `Filter`:

```json
"each": { "rows": { "path": "/products", "key": "id",
                    "sort":   { "from": "/ui/sort" },
                    "filter": { "from": "/ui/filter" },
                    "template": { … } } }
```

`sort` and `filter` are given literally or, as here, read from the model:

```json
"ui": {
  "sort":   { "by": "name", "direction": "ASC" },
  "filter": [ { "field": "name",  "op": "contains", "value": "bo" },
              { "field": "price", "op": "lt",       "value": 10 } ]
}
```

- The model stays as it is. Only the order and number of copies change,
  so every binding keeps its real path: the row shown first may still be
  `/products/3`.
- Writing `/ui/sort` or `/ui/filter` resolves the region again. A search
  field bound two-way to `/ui/filter/0/value` filters a table with no
  code at all.
- A filter is a list of conditions, all of which must hold. The operators
  are a closed set — `eq`, `ne`, `lt`, `le`, `gt`, `ge`, `contains`,
  `startsWith` — and a condition whose `value` is empty is skipped.
- Both resolvers must agree, so the comparison is fixed: two numbers
  compare numerically, anything else as strings, case-insensitively by
  code point. That is not locale collation — see the open questions.
- This is for arrays the model holds **completely**. A table that pages
  on the server keeps sorting on the server: it declares no `sort`, and
  a handler or watcher loads the rows in the new order.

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
  never code on the wire. Filter conditions are the one place a
  comparison lives in the tree, and they are data, not an expression.
- **No formatter functions and no named models.** UI5 has both; it also
  runs in one place only. Formatting is the field type's job
  (`CURRENCY`, `DATE`, `PERCENT`), and one model with areas (`/data`,
  `/ui`) does what several named ones do with one path syntax fewer.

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
    "sort": { "from": "/ui/sort" },
    "template": { "type": "row", "bind": { "id": "id", "data": "" } } } },
  "bind": { "selectedRowId": "/ui/selected", "selectedRowPath": "/ui/selectedPath",
            "sortColumn": "/ui/sort/by", "sortDirection": "/ui/sort/direction",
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
  two-way: clicking a row writes `/ui/selected`. `selectedRowPath` is a
  write-only companion: it receives the *model path* of the selected
  element (`/products/1`), which the client knows from the `each` region
  and keeps correct by key when the array is reordered.
- **Sorting is a loop through the model.** A click on a header writes
  `/ui/sort/by` and `/ui/sort/direction`; the region's `sort` reads the
  same object and reorders the rows. With server-side paging, leave
  `sort` off the region and let a watcher (browser) or a handler (server)
  load the rows by writing `/products` and `/ui/page`.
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

A table on the left, a form for the selected row on the right. The form
takes its scope from the path the table writes:

```json
{ "type": "form", "id": "detail",
  "context": { "from": "/ui/selectedPath" },
  "bind": { "visible": "/ui/selectedPath" },
  "fields": [
    { "type": "field", "id": "d-name",  "label": "Name",  "editable": true,
      "bind": { "value": "name" } },
    { "type": "field", "id": "d-price", "label": "Price", "fieldType": "CURRENCY",
      "editable": true, "bind": { "value": "price" } } ],
  "actions": [
    { "type": "action", "id": "d-cancel", "label": "Cancel",
      "bind": { "enabled": "/$pending" },
      "onClick": { "behavior": "RESET_MODEL" } } ] }
```

1. The user clicks the second row. The table writes `"/products/1"` to
   `/ui/selectedPath`.
2. The form's context changed: it is resolved again, `name` now being
   `/products/1/name`, and shown.
3. The user edits the name. The field writes `/products/1/name` — the
   element the table row is bound to, so the row follows as they type.
4. "Cancel" puts the element back as it was (see "Pending changes").

No handler, no copy of the row, and nothing that looks an element up by
its id: the table knows the path, and a path is all a context needs.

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

- `UiPatch` and `UiPage` get `messages`, see "Messages".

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
`(node id, attribute)` pairs bound to it, plus the regions that must be
resolved again as a whole: an `each` bound to an array path or reading
its `sort`/`filter` from the model, and a `context` read from the model.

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

By default a field writes on `change` — when the user leaves it — as
UI5 does; writing on every keystroke is a choice per field, for a search
box or a mirrored label.

**An array changes** — an upsert at or above an `each` path that alters
which elements exist. The region is resolved again and applied:
first as a `REPLACE` of the container, later by matching the keyed ids
against what is on screen (`APPEND`, `REMOVE`, per-row `MERGE`) — the
rules of `TreeDiff`, on the client.

### Pending changes

The dirty set is more than a transport detail; UI5's OData model exposes
the same thing as `hasPendingChanges` and `resetChanges`, and both are
worth having.

With every dirty path the store keeps the value it had before the first
write. That is all three operations need:

```ts
bus.model.changes("/data")   // the dirty paths below /data, with their values
bus.model.commit("/data")    // they are saved: forget them and their old values
bus.model.reset("/data")     // put the old values back, through the normal write path
```

- **`/$pending`** is a model value the store maintains: `true` while
  anything is dirty. It is bound like any other —
  `"enabled": "/$pending"` on Save and on Cancel — and the bus can ask
  before navigating away while it is set. Keys starting with `$` belong
  to the client; a server neither sends nor accepts them.
- **`RESET_MODEL`** is a built-in trigger behaviour that calls `reset`,
  optionally for the path in the trigger's `url`, so a Cancel button
  needs no handler.
- An answer from a semantic-ui server commits the paths that were sent
  with the request. A browser application talking to its own API calls
  `commit` when the save succeeded.

### Messages

A validation message is addressed to a **model path**, not to a node —
UI5's message model:

```json
{ "messages": [
    { "path": "/data/customer", "text": "Customer is blocked", "level": "ERROR" } ] }
```

The client looks the path up in the index and sets `validationError` on
the nodes bound two-way to it. Nobody binds `validationError` by hand,
and a value shown in two places is marked in both.

- A response that carries `messages` replaces the current set; `[]`
  clears it; a response without the property leaves it alone.
- Writing a path drops the messages on it: the user is fixing it.
- A message whose path no field on the screen binds is shown as a toast,
  so nothing the server said is lost.
- `resolve` takes the messages as a third input, so a page rendered on
  the server — also the answer to a form posted without JavaScript —
  comes out with the same `validationError` attributes and therefore the
  same markup.
- A browser application sets them itself: `bus.model.messages([...])`.

On the server this suits what exists: Bean Validation already reports a
property path per violation, which the stateful module turns into a
model path as it turns one into a field name today.

### Is a diff of the model computed in the browser?

**Not against a semantic-ui server — in neither direction.**

- *Incoming:* the server sends upserts; they already say what changed.
  The index turns each into merges by lookup, not by comparison.
- *Outgoing:* the dirty set is a write log. The bus knows what the user
  changed because it performed the writes; comparing against a snapshot
  of the last server state would cost a second copy of the model to find
  out the same thing.

Two cases do compare. The array case above matches *resolved UI nodes by
id*, not model data. And a `set` of a whole subtree — a REST backend
answering with the complete resource — checks the paths bound below it
and merges only those whose value differs; see "UI in the browser, model
from a REST backend".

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
    model: { data: {}, ui: { loading: true } },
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
    if (res.status === 422) { ctx.model.messages(await res.json()); return; }
    ctx.model.messages([]);
    ctx.model.set("/data", await res.json());
    ctx.model.commit("/data");            // saved: nothing pending any more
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
- **Errors find their field by path.** The API answers a 422 with
  `[{ "path": "/data/customer", "text": "…" }]`; if it reports field
  names instead, the handler maps them to paths.
- **Loading state is model too.** A spinner's `visible` bound to
  `/ui/loading`; Save's `enabled` bound to `/$pending`.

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
- **Editor.** `bind`, `each` and `context` become properties in `NodeRegistry`;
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
- **Input that is not a value.** "abc" in a number field cannot go into
  the model. `FormBinding` keeps such input next to the model with its
  message; the client store needs the same: the text stays in the field,
  the path gets a message, the model keeps its last valid value.
- **Collation.** Sorting strings by code point puts "Ärger" after
  "Zebra". Locale-aware order means `Intl.Collator` and
  `java.text.Collator` agreeing, which they do not promise to.
- **A selected row that is filtered away.** `/ui/selectedPath` still
  names a real element, so the detail pane would stay open on a row the
  table no longer shows. Clear the selection, or leave it?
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
5. `context`, static and read from the model; `selectedRowPath`.
6. Pending changes (`/$pending`, `reset`, `commit`) and messages.
7. `sort` and `filter` on `each`.
8. Stateful: the model diff around the handler.
9. Editor support.
