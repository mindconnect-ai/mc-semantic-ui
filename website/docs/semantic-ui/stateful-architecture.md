---
title: How stateful views work
sidebar_position: 13
---

# How stateful views work

This page describes the machinery under [Stateful views](./stateful-views.md):
which parts exist, what each one keeps, and what happens on the way from a
click to a patch. To build a page, start with the
[tutorial](./stateful-tutorial.md). You do not need this page for that.

## The idea

A view is a function from state to tree. On every request the framework
loads the state, makes a fresh view object, runs `render`, and throws the
view away again. Listeners are lambdas bound while `render` runs, so they
are rebuilt on every request and never stored. Only two things survive
between requests: the **state**, as JSON, and the **page the client was last
sent**, which the next diff runs against. Everything else is made per call.

## The parts

| Part | Job | Keeps | For how long |
|---|---|---|---|
| Browser client (core `SuiEventBus` + renderer) | Fires triggers one after the other (`UiPage.sequentialTriggers`), applies `UiPage`/`UiPatch` answers, opens push streams | The DOM; the page's `requestHeaders` (the client-state packet) | The page's lifetime |
| `SuiViewEndpoint` | Mounts the views on the endpoint framework: a `GET` per route, one `POST` for all events, one `GET` per push stream. Turns engine results into HTTP answers (JSON, or a redirect for no-JS) | Nothing | — |
| `SuiViewEngine` | Opens, shows and applies events to instances: load, render, handler, render, diff, keep | The registered views, 64 striped locks, the `TreeDiff`, the push broker | The application's lifetime |
| View and component classes | `initialState`, `render`, listeners | Nothing between requests (a new object per call) | One request |
| Listener table | Maps `nodeId/event` to the handler bound in this render, for the view and every component in it | Lambdas | One render |
| `TreeDiff` | Compares the old and new page JSON and returns `MERGE`/`APPEND`/`REMOVE`/`REPLACE`, or "send the page" | Nothing | — |
| `IdStabilizer` | Renames the nonce-carrying column ids the core hands out per call, so two renders produce equal JSON | Nothing | — |
| `ViewStateHolder` | Where an instance lives: `ServerViewStateHolder` (a store and an id in the address) or `ClientViewStateHolder` (a signed packet in a header) | See [Where the state lives](#where-the-state-lives) | — |
| `ViewStateStore` | SPI for server-side instances: `load`, `insert`, `update` (compare-and-set on the version), `delete`, `expireIdle`, `trimOwner`. `InMemoryViewStateStore` ships | Per instance: route, view class, owner, version, state JSON, last page JSON, pending toasts | Until idle for 30 minutes (default), or trimmed past 50 per owner |
| `PushBus` | SPI between `publish(topic)` and the nodes. `InMemoryPushBus` ships | Its listeners | Application |
| `PushBroker` | This node's open push streams: page id, topics, sink; heartbeats | Open connections | While the stream is open |

## Opening a page

1. `GET /customers` reaches `SuiViewEndpoint`. The caller's **owner** is the
   principal's name, or a random token kept in the `UiSession` for an
   anonymous caller.
2. With an instance reference in the address (`?_v=…`, server state only),
   the engine **shows** that instance: it loads it, renders the stored state
   again (the data may have moved on), stores the new page and bumps the
   version. An unknown, expired or foreign reference falls through to step 3.
3. Otherwise the engine **opens** one: the holder creates an instance (a
   random 128-bit id on the server, a page id in the client), the factory
   makes the view, `initialState(params)` makes the state, `render` builds the
   tree, and the page JSON is stabilised. State and page are kept: inserted
   into the store, or sealed into a packet.
4. The answer is a `UiPage` whose `navigate` is the instance's address
   (`/customers?_v=<id>` on the server; the route and its query in the
   client), plus `Sui-View-State` in the client (on the server,
   `Sui-State-Version` names the version for logs; nothing reads it). Every
   page is marked `sequentialTriggers`, so the SPA fires its triggers one
   after the other. In the client, `UiPage.requestHeaders` tells the SPA to
   send the packet back with every trigger. If the render subscribed to topics, `activeStreams` names the
   page's push stream. A no-JS browser is redirected to the address first,
   so that a reload does not open yet another instance.

## An event, end to end

```mermaid
flowchart LR
  before["Browser<br/>the user clicks"]
  subgraph server["Server"]
    direction TB
    load["2 · Load the state"]
    bind["3 · render(state)<br/>binds the listeners"]
    listener["5 · Run the listener<br/>it changes the state"]
    again["6 · render(state) again"]
    keep["7 · Keep the new state"]
    diff["8 · Compare old page and new page"]
    load --> bind --> listener --> again --> keep --> diff
  end
  after["Browser<br/>9 · changes only those nodes"]
  before -- "1 · event + form values" --> server
  server -- "patch: what changed" --> after
```

A click goes to the server with the form's values. The server loads the
state, renders once to find the listener, runs it, renders again and sends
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
   refreshes alike (`sequentialTriggers`): each answer is a patch against
   the page the answer before it left, so they must be applied in order.
   With the state in the client, it also adds the packet header, which each
   answer replaces for the next request.
2. **Load.** The engine takes a lock for the reference (striped, per JVM),
   and the holder loads the instance. On the server: from the store, checking
   the owner and the idle timeout. In the client: from the packet, checking
   the HMAC signature, the owner tag and the age. Both check that the route
   still names the same view class. Anything that fails is an "unknown instance": the
   answer reopens the route with a toast saying the page had expired.
3. **Render #1.** A fresh view renders the loaded state. This is how the
   listener table for the click is rebuilt: handlers are never stored, so the
   only way to find the one for `editor.save/click` is to render the page
   the client was looking at. No handler under that key means the control is
   gone, and the answer says so.
4. **The old page.** The diff needs the page the client has. On the server
   it is the page JSON stored with the instance. In the client, render #1
   *is* that page, as long as the data did not change: its hash is compared
   with the one in the packet, and if it differs there is no old page.
   After the handler (step 5), the values it read from the event go into
   their fields on this page: that is what the screen shows. So a form the
   handler cleared is patched empty, and a field showing what was typed is
   left alone; input no handler read stays as the user left it.
5. **Handler.** The listener runs with a `UiEvent` (node, event, row, form
   values, uploads, principal). It changes the state and may record intents:
   toasts and a navigation. An exception leaves the stored state untouched
   and comes back as an error toast.
6. **Render #2** of the changed state is the page the client should see,
   including its dialogs and topics.
7. **Keep.** The version is bumped, and state and page are written back.
   On the server, `store.update` is a compare-and-set on the version. If
   another node won the race, the engine applies the event once more to the
   fresh state, and a second loss answers "please reload". In the client, a
   new packet is sealed. A packet over `maxClientStateBytes` (4096) is a
   programming error and fails naming the view.
8. **Diff and answer.** `TreeDiff` compares the two page JSONs and returns
   a patch. The whole page is sent instead when the patch would weigh more
   than 60 % of the page, when there is no old page, or when the page
   subscribes to topics for the first time (only a page can open a stream).
   A `navigate(...)` to another view's route answers with that view's new
   page. Toasts ride on the patch or page.
9. **Apply.** The event bus applies the operations by id, shows the toasts,
   and takes over the returned packet header for the next trigger.

A dialog's ×, its backdrop and Escape fire the dialog's `onClose` trigger,
an event like any other (`dialog/close`); the bus does not remove the
overlay by itself, the answer's `REMOVE` does. A view binds it with
`on(dialog).close(...)`; a dialog declared without one gets a listener that
changes nothing, so the user's close is answered with the dialog still
there.

**Why twice?** Because listeners are not state. Keeping handlers between
requests would mean serialising lambdas, or pinning the view object to one
node. Rendering again is cheap, and it makes any node able to serve any
event. The cost is that `render`, and every data source it calls, runs twice
per event.

## Where the state lives

| | `ServerViewStateHolder` (`SERVER`) | `ClientViewStateHolder` (`CLIENT`) |
|---|---|---|
| Travels | The instance id: in the address (`?_v=`) and every event URL | The whole instance: `Sui-View-State` header on every answer and every event |
| Stored | Instance in the `ViewStateStore`: state, last page, version, owner, touched time | Nothing |
| Packet | — | `1.<body>.<signature>`: deflated JSON of route, view class, address, keyed owner tag, version, issue time, page hash, page id, state; HMAC-SHA256; base64url |
| Checked on load | Owner equal; idle timeout; the route still maps to that view class | Signature; owner tag; issue time within the idle timeout; the route still maps to that view class |
| Old page for the diff | The stored page | Render #1, if its hash equals the packet's |
| Concurrent events | Version compare-and-set, one retry | Nothing to detect: the client queues its triggers, and the server keeps nothing. An older packet sent again is accepted while it is within the idle timeout |
| Size | Store's business | Capped at 4096 encoded bytes |
| Reload | Same instance | Fresh instance from `initialState` |

The packet is signed, not encrypted. The user can read the state but cannot
change it, and the owner appears in it only as a keyed hash.

## Components

A component is not a separate thing on the page. `child(name, state,
component)` renders it inside its parent's render, into the same page:

- **State** is a field of the parent's state, so the page still has one
  JSON document. The engine never sees component states on their own.
- **Ids** get a prefix: the chain of child names joined by `.`
  (`editor`, `editor.line-7`). `id("save")` spells `editor.save`. Binding a
  listener or declaring a dialog with an id outside the component's prefix
  is refused, which keeps two instances of a component apart.
- **Listeners** go into the **one listener table** of the page, under their
  full ids. A component's handler is wrapped with `UiEvent.within(prefix)`,
  which presents form values named `editor.name` as `name`. That is why the
  same `FormBinding.submit` works in a view and in a component.
- **Intents** (`toast`, `navigate`, `dialog`, `subscribe`) are recorded on the
  page the component renders into. Callbacks to the parent are plain Java
  calls within the same handler, so they change the parent's state in the
  same event.

## Forms and tables

`FormBinding` and `TableBinding` are helpers built on the same primitives
any view uses. The engine knows nothing about them. A form is a state type
(`FormState`: input and messages), a render (`form(...)` turns the fields
into `UiField`s with ids through `id(...)`), and a reader (`submit` reads the
event's values, converts, checks, and writes messages into the state).

A table is a state type (`TableState`: page, sort, row being edited and its
`FormState`), a render (`table(...)` asks the data source for the rows on
screen and binds `sort`, `page`, *Load more*, *Edit*, *Save* and *Cancel*
with `on`/`onRow`), and the row-save callback. Rows never go into the state.
They are part of the rendered page, which is why the diff can append or
merge single rows.

## Push

```mermaid
flowchart LR
  app["Application<br/>something changed"]
  subgraph server["Server"]
    direction TB
    broker["2 · Find the open pages<br/>that subscribed to the topic"]
    event["5 · The normal event path:<br/>render, compare"]
  end
  page["Browser<br/>a page that called subscribe(topic)"]
  app -- "1 · publish(topic)" --> broker
  broker -- "3 · signal: refresh" --> page
  page -- "4 · refresh event" --> event
  event -- "6 · patch: what changed" --> page
```

The server never pushes content. It only tells the page that something it
cares about changed; the page then asks, and gets a patch like after any
click. The page keeps one open connection to the server for the signal.

<details>
<summary>The same path as a sequence diagram, with every class involved</summary>

![Push: notify, then fetch](/img/semantic-ui/stateful-push.svg)

*Source: [stateful-push.puml](/img/semantic-ui/stateful-push.puml)*

</details>

`subscribe(topic)` in `render` declares a topic for this render, just as
`dialog(...)` declares a dialog. A page with topics names one push stream
in `UiPage.activeStreams` (`sui-push-<page id>`), and the SPA opens it:
`GET /sui/s/{instance}/push`. The endpoint serves it only to the page's
owner, and only for the topics the page's render declared. On the server
those come from rendering the stored state. In the client they come from a
token signed with the packet's key and carried in the stream's address.

`publish(topic)` goes to the `PushBus`, and every node's `PushBroker`
listens. The broker finds the connections whose page declared the topic and
sends each an SSE `trigger` event, on a virtual thread. The event carries
the page's refresh trigger, `POST /sui/s/{instance}/sui-page/refresh`. The
event bus fires it through `dispatch`, like a click. The engine runs the
normal event path with an empty handler: render, render, diff. Publishes
that arrive while a page has been told but has not refreshed yet are merged
into one signal. A heartbeat every 20 seconds finds streams whose client is
gone.

What differs per location is only step 4 of the event path. On the server
the old page is stored, so a push answers with a real patch. In the client
the data has changed, so render #1 no longer matches the packet's hash and
the answer is the whole page.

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

## What runs where

- **Per request:** the view object, its components, the listener table, the
  `UiEvent`, the rendered trees. Nothing of it is shared, so views need not
  be thread-safe. Collaborators handed to the factory are shared, and those
  must be.
- **Per instance:** state JSON and page JSON, in the store or the packet.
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
