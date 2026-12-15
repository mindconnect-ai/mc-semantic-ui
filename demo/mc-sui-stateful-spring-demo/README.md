# mc-sui-stateful-spring-demo

A skeleton: how stateful views are wired under Spring Boot. Three pages — a
start page at `/`, a customer table with an edit dialog (the dialog's form
bound two-way to a bean and checked by its Bean Validation annotations), and
a chat that shows how push works — and one configuration class,
`StatefulViewConfiguration`, that holds every piece of wiring, one bean each.
For what the views can do, see `demo/mc-sui-stateful-demo` and the
[stateful views docs](../../website/docs/semantic-ui/stateful-views.md).

```bash
mvn -pl demo/mc-sui-stateful-spring-demo -am install -DskipTests   # once
mvn -pl demo/mc-sui-stateful-spring-demo spring-boot:run            # http://localhost:9095/
mvn -pl demo/mc-sui-stateful-spring-demo spring-boot:run -Dspring-boot.run.arguments=--server.port=9195
```

Open `/customers` in two tabs, edit a customer in one: the other follows by
push. Leave the email empty or misspell it and *Save* shows the annotation's
message under the field. Open `/chat` in two browsers and write in one: the
other shows the message without a click.

### Starting it from the IDE

The stylesheet and the client script (`/sui/sui.css`, `/sui/eventbus.js`) are
built by Maven into `core/mc-semantic-ui-core/target/classes`. When the IDE
rebuilds that module itself, they are gone: the page then shows without any
styling and nothing answers a click without a reload. Build them again with

```bash
mvn -pl core/mc-semantic-ui-core process-classes
```

or let the IDE build through Maven (IntelliJ: *Settings → Build Tools → Maven →
Runner → Delegate IDE build/run actions to Maven*).

## What is wired where

| Bean | Class | Why |
|---|---|---|
| `suiViewSettings` | `SuiViewSettings` | built from `demo.views.*` in `application.yaml` (`ViewProperties`): state location, client key, idle timeout |
| `viewStateStore` | `InMemoryViewStateStore` | where instances live while the state is on the server |
| `beanValidation` | `BeanValidation` | wraps Spring Boot's own `jakarta.validation.Validator` (from `spring-boot-starter-validation`) |
| `suiViewEndpoint` | `SuiViewEndpoint` | the views; a `UiEndpoints`, so `mc-semantic-ui-endpoint-spring` mounts it with no controller. Each factory closes over the Spring beans its page needs (`CustomerService`, `BeanValidation`) — collaborators are parameters of the `@Bean` method |
| `pushCustomerChanges` | `ApplicationListener` | turns the service's `CustomerChangedEvent` into `views.publish(CustomerPage.CUSTOMERS)`; the service knows nothing of the views, so there is no dependency cycle |
| `pushChatMessages` | `ApplicationListener` | the same for the chat: `ChatMessagePostedEvent` → `views.publish(ChatPage.MESSAGES)` |
| `spaShell` | `UiAppShell` | a browser gets the page server-rendered plus the SPA bootstrap (`static/spa/spa-bootstrap.js`); push and the client state location need the SPA |
| `customerService` | `CustomerService` (`@Service`) | in-memory data, a plain Spring bean |
| `chatService` | `ChatService` (`@Service`) | the chat's last 200 messages in memory, thread-safe; posts from a server thread on request |

The pages and the component are plain classes, not beans: the endpoint makes a
`HomePage`, `CustomerPage` or `ChatPage` for every call through the factory. Spring's `ObjectMapper` is
handed to the endpoint, so pages are written the way Spring writes the rest.

## A page at `/`

`HomePage` is a stateful page like the others, `@SuiRoute("/")`, registered
first: `GET /` opens it, a browser without script is sent on to `/?_v=<id>`,
its events and push stream live under `/sui/s/…` as everyone's, and `/sui/**`,
`/spa/**` and the other pages are not touched by it. If `/` should only lead
somewhere, leave `HomePage` out and redirect instead — with the endpoint
framework `router.handle(UiRoute.get("/"), request -> UiResponse.navigate("/customers"))`,
with Spring `registry.addRedirectViewController("/", "/customers")` in a
`WebMvcConfigurer`. Not both: a page at `/` comes before a Spring redirect
there (`RootRedirectWiringTest`).

## How push works — follow one message

Open `/chat` in browser A and in browser B (two browsers, or a private
window: two sessions, two owners). Each lands on its own instance,
`/chat?_v=<id>`, and the page names a push stream in its `activeStreams`;
the SPA opens it at once: `GET /sui/s/<id>/push`, a request that stays open.
Now type *Hello* in A and press Enter:

1. **A's click.** A posts `POST /sui/s/<A>/send-action/click` with
   `{"author":"…","text":"Hello"}`. `ChatPage.send` reads the form
   (`writeRecordIfValid`), calls `ChatService.post` and gives the model a
   new `Draft` with the name and no text. A's answer is a patch: its status
   line, an `APPEND` of the message and the text field emptied.
2. **Service → Spring event.** `ChatService.post` stores the message (the
   last 200 are kept) and calls `publishEvent(new ChatMessagePostedEvent(id))`.
   The service does not know the views.
3. **Event → `views.publish`.** The `pushChatMessages` listener in
   `StatefulViewConfiguration` calls `views.publish(ChatPage.MESSAGES)` — the
   topic `chat-messages`. That renders nothing; it returns at once.
4. **PushBus → PushBroker.** The endpoint's `InMemoryPushBus` hands the topic
   to the `PushBroker`, which knows every open stream of this node and the
   topics its page's last render listened to — every `/chat` page, from
   `on(MESSAGES, …)` in `ChatPage.render`.
5. **SSE `trigger` on B's stream.** On a thread of its own the broker writes
   to B's stream
   `event:trigger` / `data:{"url":"/sui/s/<B>/sui-topic/chat-messages","method":"POST",…}`,
   then `event:done`. No data travels: the trigger only says "ask".
6. **B asks.** B's client fires the trigger like a click:
   `POST /sui/s/<B>/sui-topic/chat-messages`, through the same queue as its
   clicks, so it never races one.
7. **The topic's listener.** The engine loads B's instance, renders it once to
   bind its listeners, and runs the listener of `chat-messages`: it moves
   `shownUpTo` to the newest message, counts the push and notes the time.
8. **Render → diff → APPEND.** The second render shows the new message; the
   difference to the page B has is
   `MERGE status {"text":"Last update: by push at … · pushes received: 1"}` and
   `APPEND messages {"type":"list","items":[{"id":"message-7","label":"Alice: Hello",…}]}`.
   B's client adds one `<li>`; the list sticks to the newest
   (`stickToLatest`). Nothing touches B's fields, so what B is typing stays.

A gets a trigger for its own message too; its answer only counts the push.
*Post from the server in 3 seconds* starts the same chain at step 2 from a
virtual thread (`ChatService.postFromServerIn`): no click in any browser,
and both tabs show the message. Once a tab shows 50 messages, a new one is a
`REMOVE` of the oldest and an `APPEND`; a tab that missed very many at once
gets the whole page.

**In the browser.** Open the developer tools' network tab, filter by `sui`:
the `push` request stays pending (some browsers show its events only when it
ends); each message brings one `sui-topic/chat-messages` POST whose response
is the patch above. To watch the stream itself live:

```bash
curl -s -c jar -H 'Accept: application/json' localhost:9095/chat | grep -o '"resumeUrl":"[^"]*"'
curl -N -b jar -H 'Accept: text/event-stream' localhost:9095/sui/s/<id>/push   # the url from above
```

and post in a browser: `event:trigger` appears, after a `:heartbeat` comment
that comes at once and every 20 seconds.

**Several server nodes.** `InMemoryPushBus` reaches the streams of the node
that published only. A tab whose stream is open on node 2 hears nothing of a
message posted on node 1 — and with the state on the server its instance also
has to be found there (sticky sessions, or the PostgreSQL store). A cluster
passes a `PushBus` over something all nodes share (database notifications, a
message broker) to the `SuiViewEndpoint`; none is shipped yet.

**A tab that was asleep.** While the stream's connection survives, triggers
sent meanwhile wait in it and are fired on waking. If it did not survive —
the client takes a stream that was silent for 60 s for lost, the server drops
one whose heartbeat cannot be written — the page does not open it again by
itself: the client reopens a page's streams only when it applies a whole
page (a reload, a navigation; `eventbus.ts`, `reconnectMissingStreams`).
Until then the tab is deaf; clicks still work, and their answers bring what
the click changed. A reload opens the stream again and runs the page's topic
listeners at once (`SuiViewEngine.show`), so the tab catches up on what it
missed — publishes are not kept for it.

## Switching the state location and the store

- **State in the client**: `SUI_STATE_LOCATION=CLIENT SUI_CLIENT_STATE_KEY=$(openssl rand -base64 32)`
  before the run. Every node needs the same key; without one the endpoint
  refuses to start. Never commit a key.
- **PostgreSQL store** for a cluster: add `mc-semantic-ui-stateful-postgres`,
  `spring-boot-starter-jdbc` and a driver, set `spring.datasource.*`, and
  replace the store bean:

  ```java
  @Bean
  ViewStateStore viewStateStore(DataSource dataSource) {
      var store = new PostgresViewStateStore(dataSource);
      store.createSchema();            // or the DDL in your migrations
      return store;
  }
  ```

## Who the user is

The endpoint adapter passes `HttpServletRequest#getUserPrincipal()` as the
request's user, and an instance belongs to that principal. Without a login —
as here — it belongs to a random token in the `HttpSession` (the `JSESSIONID`
cookie), so two browsers never see each other's instances. Add Spring
Security and its filter chain sets the principal; nothing in the views
changes. A principal from somewhere else goes in through a
`UiRequestCustomizer` bean (`request.user(...)`).

Stopping the app while a page has its push stream open waits for Spring's
graceful-shutdown period (up to 30 s): the open stream counts as a running
request.
