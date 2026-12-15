# mc-sui-stateful-demo

The shop's product admin, written as **stateful views**: one class per
screen, Java listeners on the nodes, no controller per action. The server
keeps the state and sends only what changed. No web framework: the views are
registered on a `SuiViewEndpoint` and served by the JDK's own HTTP server
(`mc-semantic-ui-endpoint-jdk`), all in `StatefulDemo`.

```bash
mvn -pl demo/mc-sui-stateful-demo -am install -DskipTests   # once
mvn -pl demo/mc-sui-stateful-demo exec:java                   # http://localhost:9094
mvn -pl demo/mc-sui-stateful-demo exec:java -Dexec.args=9194  # another port
mvn -pl demo/mc-sui-stateful-demo exec:java -Dexec.args="9194 client"  # state in the client
mvn -pl demo/mc-sui-stateful-demo exec:java -Dexec.args="9194 server file /tmp/sui-views"   # state in files
mvn -pl demo/mc-sui-stateful-demo exec:java \
    -Dexec.args="9194 server postgres jdbc:postgresql://localhost:5432/postgres <user> <password>"
```

Product data lives in memory and is re-seeded on every start. The view state
is in memory too, unless a third argument names a store: `file <dir>` or
`postgres <jdbcUrl> <user> <password>` (the demo creates the table). With
either, stop the server, start it again and reload a counter page: the count
is still there. As this server keeps its sessions in memory, the demo then
names each browser by a long-lived cookie and treats it as the signed-in
user — a stand-in for a login, so the instances still have their owner after
the restart.

## What to look at

- **`ProductsPage`** — search, a table declared once as a `TableBinding`
  (sortable columns, eight rows at a time with *Load more*, name, price and
  active edited in the row — in SPA mode), a dialog for a new product or all
  fields, delete with confirm. Every button is an `on(node).click(e -> …)`
  next to the node it belongs to. The model holds what the page shows — the
  query, the rows, the product being edited —; the listeners change it and
  load the rows anew, the framework keeps it between requests as JSON.
- **Push** — `ProductsPage` declares `PRODUCTS = Topic.of("products")` and
  listens in its render with `on(PRODUCTS, () -> reload(model))`; the repository's `onChange`
  publishes it on every save and delete. Open the products in two tabs in SPA
  mode, save a product in one, and the other reloads its rows and shows the
  change without a click.
- **`ProductEditComponent`** — the form in the edit dialog as a component: created
  in the page's render, declared as a dialog whose title follows the product,
  `dialog(product -> product.id() == null ? "New product" : "Edit product", editor)`,
  and opened by *New product* and *All fields* with
  `openDialog(editor, product)` (its ids are `product-edit.…`, after the class); it fires `saved`
  and `cancelled`, which close it. Its fields, rules and per-field messages come from one
  `FormBinding` declared at the top.
- **`SupplierPage`** (`/supplier`) — two-way binding with a mutable bean:
  the `Supplier` lives in the page's model, its Bean Validation annotations
  (via `mc-semantic-ui-stateful-validation`) check the form, mark fields
  required and set `min`/`max`. In SPA mode each field is checked as you
  leave it and a valid value goes straight into the bean — the summary line
  follows. `ProductEditComponent` stays the record / one-way example.
- **`CounterPage`** — the smallest possible page. Reload the page and the
  count survives; open the address in a second tab and it gets its own
  instance. Below it, **`Counter`** is one component mounted twice, each
  with its own part of the model.
- **SSR ↔ SPA** — the page starts as plain server-rendered HTML with native
  forms; *Switch to SPA* sets a cookie, and the router's `UiAppShell` then
  adds the core's bootstrap script to every page, so the same listeners run
  over `fetch` with `UiPatch` responses. Same views, same server code.

- **State in the client** — start with `client` and the same views keep
  their state in the browser instead: every answer carries it as a signed
  packet in the `Sui-View-State` header, the SPA sends it back with the next
  click, and the server stores nothing. The address shows no `?_v=`, a reload
  starts the page over, and it needs *Switch to SPA* — a plain form post has no
  packet to send and lands on a fresh page.

Open the browser's network tab in SPA mode: a click on *+1* is a `POST` to
`/sui/s/<instance>/plus-1-action/click` and a response of one `MERGE` naming
the text that changed.
