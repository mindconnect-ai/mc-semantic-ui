---
title: How stateful views work
sidebar_position: 13
---

# How stateful views work

:::warning Experimental

Stateful views are new and experimental. The API, the wire format and the
stored view state may change in any release, without a migration path. Try
them, and expect to adapt your code when you upgrade.

:::

This page describes the machinery under [Stateful views](./stateful-views.md):
which parts exist, what each one keeps, and what happens on the way from a
click to a patch. To build a page, start with the
[tutorial](./stateful-tutorial.md). You do not need this page for that.

## The idea

A view is a function from model to tree. On every request the framework
loads the stored state, makes a fresh view object, runs `render`, and
throws the view away again. `render` creates the components, binds every
listener (clicks, child events, topics) and declares the dialogs; listeners
are lambdas, so they are rebuilt on every request and never stored. Only two things survive between requests: the **state**, as
JSON, and the **page the client was last sent**, which the next diff runs
against. Everything else is made per call.

The state is the view's **model**, the **form input the framework keeps**
(what the user typed that did not pass its checks yet) and the **open
dialogs** with their models:

```json
{"model": {"customers": […], "calls": {"label": "Calls", "count": 10}, "mails": {…}},
 "forms": {"customer-edit.form": {"input": {"name": "A", "email": "ada@example.com"},
                                  "errors": {"name": "At least 2 characters."}, "basis": "c7005ef1"}},
 "dialogs": {"customer-edit": {"id": "c1", "name": "Ada Lovelace", "email": "ada@example.com", "tags": ["vip"]}}}
```

`forms` is keyed by form id, `dialogs` by dialog name; each is left out
while empty. A dialog's model is read back as its component's `M`; a dialog
without a component is stored as `null`. `basis` is a fingerprint of the
bean the input was typed against: when a listener changes or replaces the
bean, the kept input is dropped. Fields marked `transient` are not stored.
An open dialog costs what its model weighs: on a small test page the state
grows from 44 to 89 characters, the client packet from 301 to 341 bytes.

## The parts

| Part | Job | Keeps | For how long |
|---|---|---|---|
| Browser client (core `SuiEventBus` + renderer) | Fires triggers one after the other (`UiPage.sequentialTriggers`), applies `UiPage`/`UiPatch` answers, opens push streams | The DOM; the page's `requestHeaders` (the client-state packet) | The page's lifetime |
| `SuiViewEndpoint` | Mounts the views on the endpoint framework: a `GET` per route, one `POST` for all events, one `GET` per push stream. Turns engine results into HTTP answers (JSON, or a redirect for no-JS) | Nothing | — |
| `SuiViewEngine` | Opens, shows and applies events to instances: load, render, handler, render, diff, keep | The registered views, 64 striped locks, the `TreeDiff`, the push broker | The application's lifetime |
| View and component classes | `initialModel`, `beforeRender`, `render`, listeners, `Event`s, `Topic` listeners | Nothing between requests (a new object per call; components are created in `render`) | One request |
| Listener table | Maps `nodeId/event` to the handler bound in this render, for the view and every component in it | Lambdas | One render |
| `TreeDiff` | Compares the old and new page JSON and returns `MERGE`/`APPEND`/`REMOVE`/`REPLACE`, or "send the page" | Nothing | — |
| `IdStabilizer`, `PageIds` | Rename the nonce-carrying column ids the core hands out per call; give every node without an id one (`parent~n`); fail on an id used twice | Nothing | — |
| `ViewStateHolder` | Where an instance lives: `ServerViewStateHolder` (a store and an id in the address) or `ClientViewStateHolder` (a signed packet in a header) | See [Where the state lives](#where-the-state-lives) | — |
| `ViewStateStore` | SPI for server-side instances: `load`, `insert`, `update` (compare-and-set on the version), `delete`, `expireIdle`, `trimOwner`. `InMemoryViewStateStore` ships | Per instance: route, view class, owner, version, state JSON (model, kept form input, open dialogs), last page JSON, pending toasts | Until idle for 30 minutes (default), or trimmed past 50 per owner |
| `PushBus` | SPI between `publish(TOPIC)` and the nodes; carries topic names. `InMemoryPushBus` ships | Its listeners | Application |
| `PushBroker` | This node's open push streams: page id, topics, sink; heartbeats | Open connections | While the stream is open |

## Opening a page

1. `GET /customers` reaches `SuiViewEndpoint`. The caller's **owner** is the
   principal's name, or a random token kept in the `UiSession` for an
   anonymous caller.
2. With an instance reference in the address (`?_v=…`, server state only),
   the engine **shows** that instance: it loads it, renders, runs the
   listeners of the page's topics (it may have missed a publish), renders
   again, stores model and page and bumps the version. An unknown, expired or foreign reference falls through to step 3.
3. Otherwise the engine **opens** one: the holder creates an instance (a
   random 128-bit id on the server, a page id in the client), the factory
   makes the view, `initialModel(params)` makes the model and loads the data
   it shows first, `beforeRender` and `render` build the tree, and the page
   JSON gets its ids completed. State and page are kept: inserted into the
   store, or sealed into a packet.
4. The answer is a `UiPage` whose `navigate` is the instance's address
   (`/customers?_v=<id>` on the server; the route and its query in the
   client), plus `Sui-View-State` in the client (on the server,
   `Sui-State-Version` names the version for logs; nothing reads it). Every
   page is marked `sequentialTriggers`, so the SPA fires its triggers one
   after the other. In the client, `UiPage.requestHeaders` tells the SPA to
   send the packet back with every trigger. If the render mounted a topic listener, `activeStreams` names the
   page's push stream. A no-JS browser is redirected to the address first,
   so that a reload does not open yet another instance.

## An event, end to end

```mermaid
flowchart LR
  before["Browser<br/>the user clicks"]
  subgraph server["Server"]
    direction TB
    load["2 · Load the stored state<br/>model + kept form input + open dialogs"]
    bind["3 · beforeRender, render #1<br/>binds the listeners, declares the dialogs"]
    listener["5 · Run the listener<br/>it changes the model, loads data"]
    again["6 · beforeRender, render #2"]
    keep["7 · Store model, forms, dialogs, page"]
    diff["8 · Compare old page and new page"]
    load --> bind --> listener --> again --> keep --> diff
  end
  after["Browser<br/>9 · changes only those nodes"]
  before -- "1 · event + form values" --> server
  server -- "patch: what changed" --> after
```

A click goes to the server with the form's values. The server loads the
model, renders once to find the listener, runs it, renders again and sends
back only the difference. The numbers are the steps below; step 4 says
where the old page for the comparison comes from.

<details>
<summary>The same path as a sequence diagram, with every class involved</summary>

![An event, end to end](/img/semantic-ui/stateful-event.svg)

*Source: [stateful-event.puml](/img/semantic-ui/stateful-event.puml)*

</details>

1. **Trigger.** Every listener is an ordinary `UiTrigger` on the node:
   `POST /sui/s/{instance}/{node}/{event}`, with `?row={id}` for a row
   action, `?page=` or `?sortColumn=&sortDirection=` for tables. The event
   bus sends the enclosing form's values (or the `payload(...)` node's)
   as the body. It queues triggers one after another, clicks and push
   triggers alike (`sequentialTriggers`): each answer is a patch against
   the page the answer before it left, so they must be applied in order.
   With the state in the client, it also adds the packet header, which each
   answer replaces for the next request.
2. **Load.** The engine takes a lock for the reference (striped, per JVM),
   and the holder loads the instance. On the server: from the store, checking
   the owner and the idle timeout. In the client: from the packet, checking
   the HMAC signature, the owner tag and the age. Both check that the route
   still names the same view class. Anything that fails is an "unknown instance": the
   answer reopens the route with a toast saying the page had expired.
3. **Render #1.** A fresh view reads the stored model, the kept form
   input and the open dialogs, runs `beforeRender` and renders. This is how the listener table for
   the click is rebuilt: handlers are never stored, so the only way to find
   the one for `customer-edit.save-action/click` is to render the page the client
   was looking at. No handler under that key means the control is gone — a
   second click on a dialog's backdrop or on a Save that closed it — and the
   event changes nothing: the answer is the (empty) difference, not an error.
4. **The old page.** The diff needs the page the client has. On the server
   it is the page JSON stored with the instance. In the client, render #1
   *is* that page, as long as the data did not change: its hash is compared
   with the one in the packet, and if it differs there is no old page.
   After the handler (step 5), the values it read from the event go into
   their fields on this page: that is what the screen shows. So a form the
   handler cleared is patched empty, and a field showing what was typed is
   left alone; input no handler read stays as the user left it.
5. **Listener.** The listener runs with a `UiEvent` (node, event, row,
   form values, uploads, principal, kept form input). It changes the model,
   loads the data the change needs (a table's reload, a list after a save),
   fires component `Event`s, whose parent listeners run right here, opens
   and closes dialogs (`openDialog`, `closeDialog`), and may record
   intents: toasts and a navigation. Opening a dialog the render did not
   declare fails here, like any other exception. An exception leaves the stored
   state untouched and comes back as an error toast. For a topic's event
   (`sui-topic/<topic>`), the listeners are those `on(TOPIC, ...)` the render
   bound, page and components alike; a topic nobody listens to any more
   changes nothing.
6. **Render #2** runs `beforeRender` again and renders the changed model:
   the page the client should see, including its topics and the open
   dialogs, each with its model. A dialog this render no longer declares is
   closed.
7. **Keep.** The version is bumped, and the state (model, kept form input,
   open dialogs) and page are written back.
   On the server, `store.update` is a compare-and-set on the version. If
   another node won the race, the engine applies the event once more to the
   fresh state, and a second loss answers "please reload". In the client, a
   new packet is sealed. A packet over `maxClientStateBytes` (4096) is a
   programming error and fails naming the view.
8. **Diff and answer.** `TreeDiff` compares the two page JSONs and returns
   a patch. The whole page is sent instead when the patch would weigh more
   than 60 % of the page, when there is no old page, or when the page
   listens to a topic for the first time (only a page can open a stream).
   A `navigate(...)` to another view's route answers with that view's new
   page. Toasts ride on the patch or page.
9. **Apply.** The event bus applies the operations by id, shows the toasts,
   and takes over the returned packet header for the next trigger.

A dialog's ×, its backdrop and Escape fire the dialog's `onClose` trigger,
an event like any other (`<name>-dialog/close`); the bus does not remove
the overlay by itself, the answer's `REMOVE` does. For every open dialog
the view binds a close that closes it, after the view's own
`on(dialog(...)).close(...)` if there is one. A closed dialog has no close
listener, so a second close changes nothing and answers with an empty patch.

**Why twice?** Because listeners are not state. Keeping handlers between
requests would mean serialising lambdas, or pinning the view object to one
node. Rendering again is cheap, and it makes any node able to serve any
event. The cost is that `render` and `beforeRender` run twice per event.

### Where the data is loaded

`render` reads only the model; it loads nothing. The data a page shows is
loaded in one of two places:

- **Into the model**, by whatever changes it: `initialModel` for the first
  page, the listener that sorts or saves, the `on(TOPIC, ...)` listener for a
  push or a reload.
  The rows are stored with the model.
- **Into a `transient` field in `beforeRender`**, before every render. Nothing
  is stored, and nothing needs reloading by hand, but every render loads.

```java
model.items = ITEM_TABLE.load(model.table, (offset, limit, sort) ->
        new TablePage<>(repository.find(sort, offset, limit), repository.count()));
```

```java
transient TablePage<Item> items;
```

```java
@Override
protected void beforeRender(Model model) {
```

Data-source calls per event, measured for a page with a 5-row table, a
*+1* button and a topic:

| Rows held | State on | open | click *+1* | sort | push | Stored |
|---|---|---|---|---|---|---|
| In the model | server | 1 | 0 | 1 | 1 | 307 chars of JSON, rows included |
| In the model | client | 1 | 0 | 1 | 1 | a 410-byte packet |
| `transient`, `beforeRender` | server | 1 | 2 | 2 | 2 | 75 chars of JSON |
| `transient`, `beforeRender` | client | 1 | 2 | 2 | 2 | a 318-byte packet |

A reload (`show`) on the server costs one call with stored rows (the topic's
listener) and two with transient rows (two renders). Stored rows cost space:
in the client the packet is capped at 4096 bytes, and a page over it fails,
naming the view and the remedies (transient fields read in `beforeRender`,
fewer rows, or the state on the server). They can also
be older than the database until a listener loads them again; a page that
listens to a topic gets that listener run by a push.

## Where the state lives

| | `ServerViewStateHolder` (`SERVER`) | `ClientViewStateHolder` (`CLIENT`) |
|---|---|---|
| Travels | The instance id: in the address (`?_v=`) and every event URL | The whole instance: `Sui-View-State` header on every answer and every event |
| Stored | Instance in the `ViewStateStore`: state, last page, version, owner, touched time | Nothing |
| Packet | — | `1.<body>.<signature>`: deflated JSON of route, view class, address, keyed owner tag, version, issue time, page hash, page id, state; HMAC-SHA256; base64url |
| Checked on load | Owner equal; idle timeout; the route still maps to that view class | Signature; owner tag; issue time within the idle timeout; the route still maps to that view class |
| Old page for the diff | The stored page | Render #1, if its hash equals the packet's |
| State | `{"model":…,"forms":…,"dialogs":…}` as JSON | The same JSON inside the packet |
| Concurrent events | Version compare-and-set, one retry | Nothing to detect: the client queues its triggers, and the server keeps nothing. An older packet sent again is accepted while it is within the idle timeout |
| Size | Store's business | Capped at 4096 encoded bytes |
| Reload | Same instance; the listeners of its topics run, then render | Fresh instance from `initialModel` |

The packet is signed, not encrypted. The user can read the state but cannot
change it, and the owner appears in it only as a keyed hash.

## Components

A component is not a separate thing on the page. The parent creates it in
`render`, and `child.of(part)` or an open dialog renders it inside its
parent's render, into the same page:

- **Model.** Its part is an object of the parent's model, so the page still
  has one JSON document. A component in a dialog has the dialog's model,
  stored under `dialogs`. The engine never sees component models on their
  own.
- **Ids** get a prefix: the path of the part in the parent's model, found
  by identity (field name, list index, map key), the name given to
  `of("name", part)`, or the dialog's name; prefixes chain with `.`
  (`customer-edit`, `customer-edit.tags`). Every id in the component's tree
  gets it; rows, list items and tree nodes keep their data's ids. A
  listener node without an id is named after its label and kind
  (`save-action`), so most nodes need no id at all.
- **Listeners** go into the **one listener table** of the page, under their
  full ids. A component's handler runs with the event as the component sees
  it (`UiEvent.child(prefix)`), which presents form values named
  `customer-edit.name` as `name`. That is why the same `FormBinding.submit`
  works in a view and in a component.
- **Events** go up. The parent listens with `on(editor.saved, ...)` in
  `render`, next to where it created the editor; the listener remembers
  the mount that bound it. `saved.fire(customer)` in the component's
  listener runs it right away, in the same event. Firing while rendering,
  or from outside the component's own listeners, is refused.
- **Topics** a component listens to with `on(TOPIC, () -> ...)` in its
  `render` count for the page while the component is rendered.
- **Intents** (`toast`, `navigate`, `openDialog`, `closeDialog`) are
  recorded on the page the component renders into.

After `render`, `PageIds` completes the page JSON: a node without an id gets
`parent~n`, n counting its id-less siblings, and a root without one is
`sui-root`. An id used twice fails the render, naming both places. See
[Components](./stateful-components.md) for the wiring from the
application's side.

## Forms and tables

`FormBinding` and `TableBinding` are helpers built on the same primitives
any view uses. The engine knows nothing about them, except that it stores
the kept form input next to the model.

A form is bound to an object of the model: `form(BINDING, bean)` shows the
bean's values, and its id is the bean's path (`form` for the part's own
root). A submit reads the event's values, converts and checks them. Valid
values are written into the bean (`writeBeanIfValid`) or built into a new
record (`writeRecordIfValid`, which the listener assigns). Invalid input is
kept per form id in the state, with its messages, and shown instead of the
bean's values until it is valid. A listener that changes or replaces the
bean drops it.

A table is a `TableState` (page, sort, row being edited) and a `TablePage`
of rows in the model. `TableBinding.load(state, source)` asks the data
source for the rows on screen. `table(...)` binds `sort`, `page`, *Load
more*, *Edit*, *Save* and *Cancel*; the sort and page listeners change the
`TableState` and call the reload function the view passed, which loads the
rows into the model again. The diff then appends or merges single rows.

Numbers are stored exactly: `BigDecimal` values keep their scale
(`19.90` stays `19.90`) in the server store and in the packet.

## Push

```mermaid
flowchart LR
  app["Application<br/>views.publish(CUSTOMERS)"]
  subgraph server["Server"]
    direction TB
    broker["2 · Find the open pages<br/>that listen to the topic"]
    event["5 · The normal event path:<br/>render, the topic's listeners,<br/>render, compare"]
  end
  page["Browser<br/>a page with on(CUSTOMERS, ...)"]
  app -- "1 · publish" --> broker
  broker -- "3 · signal naming the topic" --> page
  page -- "4 · POST sui-topic/customers" --> event
  event -- "6 · patch: what changed" --> page
```

The server never pushes content. It only tells the page that something it
cares about changed, and which topic; the page then asks, and gets a patch
like after any click. The page keeps one open connection to the server for
the signals of all its topics.

<details>
<summary>The same path as a sequence diagram, with every class involved</summary>

![Push: notify, then fetch](/img/semantic-ui/stateful-push.svg)

*Source: [stateful-push.puml](/img/semantic-ui/stateful-push.puml)*

</details>

A `Topic` is a constant both sides share,
`public static final Topic CUSTOMERS = Topic.of("customers")`. A page or
component listens with `on(CUSTOMERS, () -> ...)` in its `render`. A page
listens to the topics its last render listened to, its own and those of
the components it mounted. A page
with topics names one push stream in `UiPage.activeStreams`
(`sui-push-<page id>`), and the SPA opens it: `GET /sui/s/{instance}/push`.
The endpoint serves it only to the page's owner, and only for the topics
the page's render listened to. On the server those come from rendering the
stored state. In the client they come from a token signed with the packet's
key and carried in the stream's address.

`views.publish(CUSTOMERS)` puts the topic's name on the `PushBus`, and every
node's `PushBroker` listens. The broker finds the connections whose page
listens to the topic and sends each an SSE `trigger` event, on a virtual
thread. The trigger names the topic: `POST /sui/s/{instance}/sui-topic/customers`.
The event bus fires it through `dispatch`, like a click. The engine runs
the normal event path with the topic's listeners as the listener: render,
listeners, render, diff. Two topics published together are two triggers,
and each runs only its own listeners. Publishes of one topic that arrive
while the page has been told about it but has not fired it yet are merged
into one more signal, sent once it has; different topics never wait for
each other. A heartbeat every 20 seconds finds streams whose client is
gone.

What differs per location is only step 4 of the event path. With the rows
in the model, render #1 reproduces the old page in both locations, so the
answer is a patch with the rows that changed. With rows read in
`beforeRender` and the state in the client, render #1 already reads the new
data, its hash no longer matches the packet's, and the answer is the whole
page.

## Without JavaScript

The SSR renderer turns the same trigger into a `<form method="post">`. The
endpoint sees that the caller prefers HTML and applies the event exactly as
above. Instead of a patch it answers with a redirect back to the instance's
address (Post/Redirect/Get), whose `GET` renders the new state. Toasts are
kept with the instance (`pendingToasts`) and shown by that page.

Without JavaScript there is:

- no state in the client: there is nothing to send the packet back with, so
  the post finds its page expired;
- no push: no stream, no trigger event;
- no editing in a table row: a `<form>` cannot span a row's cells;
- no form with several buttons: the post goes to the first action's URL;

## What changed, what did not

The model rework changed what the view and its components look like and
what is stored, not how the pieces talk:

- **Changed:** the stored state is `{"model":…,"forms":…,"dialogs":…}`;
  components are created and their events and topics listened to in
  `render`; dialogs are declared in `render` and opened by listeners; ids are
  completed on the page JSON (`parent~n`, plus the duplicate check); a push
  trigger names its topic (`sui-topic/<topic>`), and a topic's event and
  `show()` run the topic's listeners; the broker waits per topic;
  `beforeRender` runs before every render; `BigDecimal`s are stored exactly.
- **Unchanged:** the client protocol (triggers, `UiPage`, `UiPatch`, the
  `Sui-View-State` header and packet format), `TreeDiff`, the
  `ViewStateStore` SPI and its stores, the `PushBus` SPI and the push
  stream.

## What runs where

- **Per request:** the view object, its components, the listener table, the
  `UiEvent`, the rendered trees. Nothing of it is shared, so views need not
  be thread-safe. Collaborators handed to the factory are shared, and those
  must be.
- **Per instance:** state JSON (model and kept form input) and page JSON,
  in the store or the packet.
  Events on one instance are serialised within a JVM by a striped lock.
- **Per node:** the engine, the in-memory store if used, the push broker
  with its streams, one daemon thread for heartbeats (started with the first
  stream), virtual threads for deliveries. Idle instances are swept by the
  next call after the reap interval (one minute); no thread does it.
- **A cluster needs** either a shared `ViewStateStore` (then any node serves
  any event; the version check handles races) or the state in the client
  with the same key on every node. For push, it needs a `PushBus` over
  something all nodes share, since `InMemoryPushBus` reaches this node's
  streams only. No sticky sessions are needed, except that a push stream is
  served by the node it was opened on.
