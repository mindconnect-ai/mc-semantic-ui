# Changelog

What changed, in the words of someone who has to decide whether to upgrade.

This is not the commit log — [the releases page][releases] has that, generated.
An entry here earns its place by telling a reader of the *library* what is
different for them: a new node type, a behaviour that changed, a bug whose
symptom they may have been living with.

The format is [Keep a Changelog][keepachangelog]; this project follows
[semantic versioning][semver], with the caveat that it is pre-1.0 and breaking
changes may land in a minor.

**Adding an entry:** put it under `## [Unreleased]`, in the section that fits.
The release workflow renames that heading to the version being cut and opens a
fresh empty one, so nothing has to be moved by hand at release time.

[releases]: https://github.com/mindconnect-ai/mc-semantic-ui/releases
[keepachangelog]: https://keepachangelog.com/en/1.1.0/
[semver]: https://semver.org/spec/v2.0.0.html

## [Unreleased]

### Added

- **Mindmap extension** (`mc-semantic-ui-ext-mindmap`): the node types
  `mindmap` and `mindmap-node` — a tree drawn sideways, each node left of its
  branches. In the browser a branch folds and opens (remembered for the life
  of the tab, so a re-rendered map comes back as it was left) and is dragged,
  with everything under it, onto another node, before or after one, or to the
  top; the map's `onMove` trigger tells the server with `{node}`, `{from}`,
  `{to}`, `{index}` and `{side}`. `balanced()` puts the top node in the middle
  with branches to both sides. Renders server-side too: layout and lines are
  CSS. With `onAdd` the map is an editor: a click picks a node, Tab types a
  new one under it and Enter one after it (`{title}`, `{to}`, `{index}`,
  `{side}`), the arrows walk the tree; with `onRename` F2 or a double click
  changes a title in place (`{node}`, `{title}`). A node's `onDetails` is a
  "…" button on it and a right click.

## [0.7.0] - 2026-12-17

### Added

- **Suggestions while typing: `UiField.suggest(UiTrigger)`.** A `TEXT` or
  `TEXTAREA` asks `GET <url>?q=<token>` for the entry under the caret once
  typing pauses, and offers the answer — a JSON array of
  `{value, label?, detail?}` — in a dropdown under the field (combobox
  semantics: arrows, Enter/Tab, Escape, click). A pick replaces only that
  entry; with `suggestSeparator(",")` it appends `", "`, which makes a
  recipient line. A `SELECT` with `suggest` becomes a searchable dropdown
  whose options come from the server, a `MULTISELECT` a row of chips. Then
  the field's own `input` and `change` fire, so `onChange` and form
  harvesting see the value. The request is a plain same-origin GET — no busy
  field, no loading indicator — and the latest one wins. `suggestMinChars`
  (default 1) and `suggestDebounceMs` (default 200) tune it. The JavaFX
  client shows such a field without suggestions.
- **Endpoints on Quarkus.** The new module `mc-semantic-ui-endpoint-quarkus`
  mounts a `UiRouter` on the Vert.x Web router of a Quarkus application: with
  the jar on the classpath, the `UiEndpoints`, `@UiEndpoint`, `UiFilter` and
  `UiAppShell` beans are served with nothing else to wire. `UiVertxMount`
  does the same by hand, and on a plain Vert.x server.
- **Server-side stateful views (experimental)**, in the new add-on
  `mc-semantic-ui-stateful`. The API may still change in any release.
  A page class has a model — a plain object holding what the page shows, the
  application's own objects included — and a `render(model)`; Java listeners
  bound while rendering — `on(UiAction.primary("+1")).click(e -> model.count++)`
  — change the model, and the framework renders again and sends only the
  difference as a `UiPatch`. No controller endpoint per action. The model is
  stored between requests as JSON in a pluggable `ViewStateStore` (no sticky
  sessions), or with `withStateLocation(CLIENT)` as a signed packet in the
  browser (needs the SPA, at most 4 KB); `transient` fields are not stored
  and are filled in `beforeRender(model)`. Registered with a factory on a
  `SuiViewEndpoint`, mounted on a `UiRouter`, so it runs on Spring and on the
  JDK server; nothing in the wire protocol changed, and it works without
  JavaScript. See `stateful/mc-semantic-ui-stateful/README.md`.
- **Stateful components.** `SuiComponent<M>` is created in the parent's
  `render` and mounted with a part of the model, `counter.of(model.apples)`:
  the part's place in the model is the id prefix every id in its tree gets,
  so one component can be mounted many times. It tells its parent through
  an `Event`, listened to next to where it is created:
  `on(editor.saved, customer -> …)`. Listeners
  without an id get one from their label; an id used twice fails the render.
- **Stateful forms.** `FormBinding` declares a form's fields once — kind,
  label, getter and setter, rules —; `form(FORM, bean)` shows an object of
  the model, `writeBeanIfValid(e, bean)` / `writeRecordIfValid(e, record)`
  write a valid submit into it (`validateOnChange()` per field as the user
  leaves it). Input that does not reach the object, and its message, is kept
  by the framework next to the model. `fieldError(e, FIELD, message)` for
  what only the server can tell; `e.child("billing")` reads a child's form.
- **Stateful tables.** `TableBinding` declares a table's columns once;
  `load(tableState, source)` fills a `TablePage` of the model for the page
  and sort the `TableState` holds, `table(binding, state, rows, reload)`
  renders it with sorting, paging or "Load more" bound. A column made with
  `TableColumn.editable(formField)` makes rows editable in place, with the
  field's kind, rules and per-field errors (needs the SPA).
- **Stateful forms: a hook for validation libraries.** `FormValidator<T>`
  — per field after the field's own rules, on the whole bean or record once
  written, and on the rendered field — attached with
  `FormBinding.validateWith(…)` or `TableBinding.validateWith(…)`.
- **Bean Validation for stateful forms**, in the new add-on
  `mc-semantic-ui-stateful-validation`: `BeanValidation.of(validator)
  .bind(Customer.class, form)` checks fields with the constraints of the
  property of the same name, the written bean or record with its class-level
  constraints, and marks fields required / sets `min`/`max` from the
  annotations. Works on forms and editable table rows; brings the API only.
- **`UiAction.primary/secondary/danger(label)`** without an id, for whoever
  binds the button to name it; `UiTable.title(...)` in the builder chain.
- **A dialog can tell the server it was closed.** `UiDialog.onClose` is fired
  by the ×, a click on the backdrop and Escape instead of the client removing
  the overlay; the answer removes it. Without JavaScript the × is a form
  posting to the trigger. `UiDialog.withId(id, title, node)` builds a dialog
  with an id. A dialog that opens takes the focus (its first field, else the
  box; a patch to an open one leaves the focus alone), and Escape closes the
  dialog the focus is in, else the topmost one — an open menu or drawer
  takes it first. In stateful views `dialog("Edit customer", editor)` in
  `render` declares a dialog and `openDialog(editor, customer)` /
  `closeDialog(editor)` in a listener open and close it; the ×, the backdrop
  and Escape close it on the server too, and which dialogs are open, with
  their models, is kept next to the page's model — a reload shows them again.
  A double click on the backdrop closes it once and shows nothing more: an
  event for a control the page no longer has changes nothing (it was a 400
  and an error toast).
- **Stateful topics: `on(TOPIC)` subscribes without a listener** — the
  publish renders the page again, for data read in `beforeRender`. A model
  whose fields are all `transient` is stored as `{}` instead of failing.
- **Stateful dialogs: the title can follow the model.**
  `dialog(product -> product.id() == null ? "New product" : "Edit product", editor)`;
  a title that changes while the dialog is open is merged. A dialog showing a
  component is named after the component's class, no longer after its title
  (`ProductEditComponent` → `product-edit-dialog`, `product-edit.save-action`).
- **Stateful forms: rules apply to an edited row.**
  `TableBinding.editWith(form)` edits rows with a form's cross-field rules and
  validator (Bean Validation included); a rule reading a field that is not an
  editable column is skipped, and a message on the whole row shows on its
  first editable cell. Before, `FormBinding.check(...)` never ran in a row.
- **`UiSection.section(entry)`** adds a ready-made `UiSectionEntry` — with an
  icon or a click listener (`on(entry).click(...)`) — in the same chain.
- **`UiPage.sequentialTriggers`** makes the bus fire a page's triggers one
  after the other, so answers that build on each other are applied in order.
  Stateful pages set it: with the state on the server, a push refresh and a
  click could be answered in order and applied the other way round, leaving
  a stale or broken screen.
- **Stateful views: a form the view clears is cleared on the screen.** The
  answer is now the difference to the page as the user left it: the fields
  whose input the handler read count with what was typed. A form reset after
  a valid submit empties its fields (it used to keep the typed text, the
  server believing they were empty already); input no handler read is still
  left alone.
- **Stateful push.** A `Topic` constant names what the application tells
  open pages: a page or component listens in its render,
  `on(PRODUCTS, () -> …)`, and `views.publish(PRODUCTS)` from anywhere runs
  only that topic's listeners on every open page that listens, then sends the
  difference — one SSE stream per page, served to its owner for the topics
  its last render listened to. A page shown again runs its topics' listeners. `PushBus` is the SPI for a cluster;
  the in-memory one reaches the pages on its own node.
- **Durable stores for stateful views.** `FileViewStateStore` keeps each
  instance as a JSON file in a directory, for a single node whose open pages
  survive a restart. The new module `mc-semantic-ui-stateful-postgres` adds
  `PostgresViewStateStore`: one table over plain JDBC on your `DataSource`,
  shared by every node of a cluster; `createSchema()` creates it.
- **`mc-sui-stateful-spring-demo`** — stateful views wired under Spring Boot, all in one configuration class.
- **A table cell can hold a node.** `UiRow.cells` (`row.cell(dataKey, node)`)
  shows a node — a field, buttons — in one cell of one row instead of its
  value, ahead of the column's `cellTemplate`; in the browser, SSR and JavaFX.
- **A stream can ask the page to fetch.** A `trigger` event on an SSE stream
  carries a `UiTrigger` that the browser client fires through `dispatch`, as a
  click would — request headers, trigger queue and answer handling included —
  and the JavaFX client fires too; it needs no target element. Send one with
  `UiEventSink.trigger(uiTrigger)`.
- **A server-rendered page opens its streams.** `SuiHtmlDocument` writes a
  hybrid page's `activeStreams` into `#sui-active-streams`, and the bus opens
  them when it takes the page over; before, only a page the bus fetched did.
- **`UiPage.requestHeaders`.** Headers the browser client sends with every
  request a trigger on the page fires to its own origin; an answer carrying
  one replaces its value, the next page replaces the set. While a page carries
  any, its triggers go out one after the other. Not in the JavaFX client.
- **An upload sends form values along with the files.** An `UPLOAD` trigger
  that names a payload node — `UiTrigger.upload(method, url, payloadNodeId)`,
  or `route.triggerFrom(nodeId)` on an upload route — sends that node's values
  as form fields beside the files: a checkbox as `true`/`false`, a list as one
  field per entry, nothing for an empty field. Until now the payload of an
  upload trigger was collected and dropped. An endpoint reads them with
  `form()` or `body(type)`; an upload without a payload sends what it always
  sent. The JavaFX client does the same for a trigger that names its payload.
- **The JavaFX client paints `UiDrawerGroup`.** Two drawers at one edge share
  it side by side or lie as a stack, pushing the content or over it, with the
  strip's grip and `onActiveChange`, as in the browser. Until now the desktop
  client did not render a group.
- **Endpoints: `UiRequest.queries()`** is the whole query string, every name
  with all its values — for an endpoint that passes on what it does not know
  by name.

### Fixed

- **A push stream hears every signal, not only the first.** The `done` sent
  after each trigger waited for a target element a push channel never has,
  and every later trigger queued behind it: a page got one push and then no
  more.
- **Opening a stateful page runs its topic listeners no more.** Without script
  the redirect to `?_v=…` counted as the page shown again; only a real reload
  runs them now.
- **A patch to a table row redraws that row only.** It used to redraw the
  whole table, which reset what the user had typed into a row being edited
  (bar the focused field) whenever another row changed or rows were loaded.
- **Server-sorted table headers work without JavaScript.** With a
  `sortTrigger`, the SSR header was a `<button type="button">` that did
  nothing until the SPA loaded; it is now a link (GET) or a one-button form.

## [0.6.0] - 2026-12-13

### Breaking in 0.6.0

- **Endpoints: a trailing slash makes no difference.** `UiRoute` drops a
  trailing slash from its path (`/` stays), and a call to `/agents/` reaches
  the route `/agents` in the router, on Spring and on the JDK server. A
  router that handled `/x` and `/x/` as two routes now refuses the second.
- **Endpoints: three more kinds of `UiResponse`.** `Done`, `Json` and
  `WithHeaders` (see Added): a `switch` over a response without a `default`
  needs three more branches.
- **Endpoints: `UiSession` has an abstract `put(key, value)`.** An own
  `UiSession` implements it.
- **Endpoints: fewer ways to build an answer.** `new UiResponse.NotFound()`
  and the four-argument `new UiResponse.File(...)` are gone; use
  `UiResponse.notFound()` and `UiResponse.file(...)`, or the full record
  constructor.
- **Endpoints: `UiResponse.WithHeaders` has four components.** Beside the
  headers it carries the cookies, and `caching` is a `UiResponse.Caching`
  (duration, and whether it is for everyone) instead of a `cacheFor` `Duration`.
- **Endpoints: a refusal carries a content type.** `NotFound`, `Forbidden`,
  `Unauthorized`, `Invalid`, `TooLarge`, `Unavailable` and `Failed` are
  `(message, contentType)`; the one-argument constructors stay, a record
  pattern with one component (or none, for `Unauthorized`) does not. Each has
  the factories `x()`, `x(message)` and `x(message, contentType)`.
- **Endpoints: `UiSession` has an abstract `get(key)`**, which reads a value
  without creating it or the session. An own `UiSession` implements it.
- **Endpoints: an upload above the limit is the router's to answer.** On a
  route of the router it no longer ends in Spring's error handling: the route
  is called, through the filters and `onError` mappings, and answers `413`
  unless a mapping says otherwise.

### Added

- **Endpoints: `UiResponse.done()` and `UiResponse.json(value)`.** The
  first answers a call that has nothing to show (`204` on the web), the second
  writes a list, a record or a single `UiNode` as bare JSON, without a page or
  patch around it. Both are new cases of the sealed `UiResponse`: a `switch`
  over it without a `default` needs two more branches.
- **Endpoints: response headers and `cacheFor`.** Any `UiResponse` takes
  `withHeader(name, value)` and `cacheFor(duration)` (`Cache-Control: private,
  max-age=…` on the web); both wrap it in the new `UiResponse.WithHeaders`.
  Only the caller of `router.dispatch` sees the wrapper: a filter gets the
  answer without it, so `instanceof UiResponse.Page` still finds every page,
  and the router puts the headers back around what the filter returns.
- **Endpoints: request headers.** `UiRequest.header(name)` reads a header of
  the call, by a name in any case; an annotated endpoint asks for one with
  `@UiRequestHeader("If-None-Match") String` or `Optional<String>`. Both
  adapters pass every header on; a transport without headers gives none.
- **Endpoints: `UiSession.put(key, value)`** replaces a value in the session
  (a null value removes it), instead of `remove` followed by `get(key, () -> value)`.
- **Endpoints: an upload above the limit reaches the router.** The adapter
  calls the route with a request whose body is marked too large; reading it
  throws `UiRequest.TooLargeException`, answered as `UiResponse.tooLarge(...)`
  or whatever `router.onError` maps it to (a toast, say). On Spring a new
  `HandlerExceptionResolver` bean does this for the multipart limit, which
  Spring hits before a route is chosen; resolved lazily, or with no
  `MultipartResolver` and the container's own limit, the route sees the same
  request. The JDK server gets `maxBodySize(bytes)`.
- **Endpoints: one address per screen, with the application's shell.** A
  `UiAppShell` (`router.shell(...)`, or a bean on Spring) answers a browser
  that loads the address of a page with the application's own SPA shell, and
  the SPA's JSON fetch of the same address gets the page: no second address
  for the data, no forward, no servlet filter. Only a `GET` answered with a
  page is replaced; files, JSON, streams and refusals go out as they are. On
  Spring it covers the pages of annotated controllers too.
- **Endpoints: the host the caller addressed.** `UiRequest.host()` is the
  name without a port, behind a proxy the outside one: on Spring the server
  name, which follows `server.forward-headers-strategy`; on the JDK server the
  `Host` header. For per-host branding.
- **Endpoints: cookies.** `withCookie(UiResponse.Cookie)` and
  `withCookie(name, value, maxAge)` set one on any answer (path, max age,
  `HttpOnly`, `Secure` — also set by Spring over HTTPS —, `SameSite`);
  `UiRequest.cookie(name)` and `@UiCookie("name")` read one.
- **Endpoints: a document of its own, and refusals with one.**
  `UiResponse.html(html)` answers HTML that is not a page of the framework, and
  `forbidden(message, contentType)` / `notFound(message, contentType)` refuse
  with a page of the application's own instead of plain text.
- **Endpoints: `cacheForEveryone(duration)`** lets a shared cache keep an
  answer too (`Cache-Control: public, …`); `cacheFor` stays private.
- **Endpoints: `UiRequest.prefersHtml()`** says whether the caller would rather
  have a page as HTML than as JSON, by the weights of `Accept`.

### Fixed

- **A resumed stream sends one `lastSeq`.** The browser and JavaFX clients
  appended `lastSeq=0` to a resume URL that already carried one
  (`?lastSeq=5&lastSeq=0`). The URL now carries exactly one: the last event
  id the client saw for that channel, otherwise the URL's own, otherwise 0.

## [0.5.1] - 2026-12-12

## [0.5.0] - 2026-12-11

### Added

- **Endpoints without a web framework.** Three new modules let UI endpoints be
  written once and mounted on whatever serves them. `mc-semantic-ui-endpoint`
  holds the neutral part: a `UiRoute` (verb and path, declared as a constant,
  which also builds the `UiTrigger` for a button: `DELETE.trigger(name)`), a
  `UiRequest` (path, query, form or JSON body, uploads, user, session), a
  `UiResponse` (page, patch, text, not found, forbidden, unauthorized, invalid,
  too large, unavailable, failed, navigate, file, stream) and
  a `UiRouter` that turns one into the other with no HTTP involved, so the same
  endpoints can be called from a test or a rich client.
  `mc-semantic-ui-endpoint-spring` mounts every route on Spring MVC beside
  existing controllers; `mc-semantic-ui-endpoint-jdk` serves them from the
  JDK's own HTTP server, for tests and demos. Existing controllers and
  `UiActions` keep working unchanged.
- **Endpoints with annotations.** A class annotated `@UiEndpoint`, with
  methods annotated `@UiGet`, `@UiPost`, `@UiPut` or `@UiDelete`, gets two
  classes at compile time. `AgentRoutes` holds its routes as constants and a
  typed method per route that builds a button's trigger
  (`AgentRoutes.delete(name)`, `AgentRoutes.save(form)`,
  `AgentRoutes.deleteRow()` for table rows); it does not refer to the
  annotated class and can be written to another package
  (`@UiEndpoint(routes = "...")`), so components can depend on routes without
  depending on endpoints. `AgentBinding` holds the router registration.
  Parameters are filled by name and type; only query values (`@UiQuery`) and
  host values (`@UiValue`) need an annotation. A method does not have to check
  for `null`: a call without the body is answered with `400` before the method
  runs (`@UiBody(required = false)` allows it), as is one without a query
  value marked `@UiQuery(required = true)` or an upload marked
  `@UiUploaded(required = true)`; `@UiQuery(fallback = "...")` fills in an
  absent value. Mistakes such as a path value
  without a parameter are compile errors. The processor is the new module
  `mc-semantic-ui-endpoint-processor`, put on the compiler's processor path;
  the Spring adapter binds annotated beans by itself. Nothing uses reflection
  at run time.
  Around the framework: host values can be given as suppliers and found by
  type, so the caller is resolved only for routes that ask
  (`request.value(UserId.class, () -> ...)`, `@UiValue UserId caller`); filters
  can belong to one group of endpoints (`router.add(endpoints, filter)`,
  `UiFilter.only(...)`); a form field sent several times keeps all its values
  (`request.fields(name)`, and a `List` in `body(Class)`); on Spring, bodies
  are read with the application's `ObjectMapper`, and a start-up warning names
  every controller method a UI endpoint has taken the place of.
- `SuiHtmlDocument` builds the HTML document around a rendered `UiPage`
  without Spring, for hosts other than Spring MVC.
  `UiPageHtmlMessageConverter` now delegates to it; its output is unchanged.

## [0.4.5] - 2026-12-08

### Fixed

- **A page no longer goes deaf without notice when its stream is lost.** A
  stream that receives nothing for 60 s — not even a heartbeat comment — is
  closed and marked `errored` (a connection that hung on a locked phone used
  to stay "open" forever); `SuiEventBus.setStreamStaleAfter(ms)` changes the
  limit, `0` switches it off. An idle stream that ends without the bus closing
  it is now reported as `errored` instead of vanishing from the registry, so a
  stream-state listener can tell the user. Streams closed on purpose (leaving
  the page, a POST taking over the channel) are still not reported.
- **A RICHTEXT field in a dialog posts what was typed.** The bus wired such
  fields only inside its root, and dialogs live outside it, so the form sent
  the HTML first served. The dialog host now gets the same post-render
  enhancement as the root.

## [0.4.4] - 2026-09-25

### Added

- **Charts you can read.** A bar, line or area chart has a value axis with
  round ticks (`250k`, `0.5`) and grid lines, and labels that thin out when a
  month of days would collide. Hovering anywhere over a column — not only the
  bar's edge — shows a tooltip at once with every series' value, the column
  lifts and the rest dims, and a dashed crosshair marks it (`crosshair(false)`
  leaves the line out). A donut's segment grows under the pointer, and its
  legend carries each value and share (`4,210,345 · 56%`) and highlights with it.
- **`UiChart.valueFormat(prefix, suffix, decimals)`** writes values as money or
  units in tooltips, legends and on the axis (`1.61 CHF`, `$1,234,567`), with
  thousands separators; without fixed decimals a small value keeps up to four
  (`0.0034`, not `0.00`).
- **Several series in one chart.** Bars are drawn side by side, or on top of
  each other with `stacked(true)` and the total in the tooltip; lines and
  areas draw one line each. Until now only the first series was drawn.

### Fixed

- **A table's row buttons wrap at every width, not only when stacked.**
  Between a phone and a desktop a table is not stacked yet, and its row
  buttons stayed on one line: with three or four of them the table grew wider
  than its container and the last button was cut off or only reachable by
  scrolling. The row-actions cell now wraps its buttons, right-aligned; on a
  wide screen nothing changes.

## [0.4.3] - 2026-09-24

### Added

- **`actionsOverflow` on `UiList`, `UiTable`, `UiForm` and `UiDetail`.** The
  button bar of a list's or table's header and the footer of a form or a
  detail can now do what a tab bar and a header's extras already could: with
  `actionsOverflow(Overflow.MENU)` it stays one row and the buttons that do
  not fit fold, from the end, into a trailing "⋯" menu (the shared overflow
  behaviour; without JS the bar wraps). A table's header actions now sit in
  a `.sui-actions` wrapper like a list's, and a button's label is one line
  (`white-space: nowrap`) — a squeezed bar wraps whole buttons or folds them,
  it no longer breaks a label over three lines inside a button.

### Changed

- **A list's rows are nodes.** `UiList.Item` is now a `UiNode` of type
  `"item"`, so a patch can name a row the way it names anything else: `REMOVE`
  takes it out, `REPLACE` swaps it for another item (`Operation.replace(id,
  item)` now compiles), `MERGE` changes a field of it — and the tree copy
  behind `bus.snapshot()` follows, where before the screen changed and the
  copy did not (the console said so: *"changed the page but not the tree
  copy"*). An item's `collapseSummaryId` now names a `text` node inside the
  `<summary>`, which takes `MERGE {"text": …}` as well as a `REPLACE`; a
  `collapseSummaryNode` can hold any node there. The wire format gains
  `"type": "item"` on every item; JSON without it is still read as items.
  TypeScript code that builds items by hand has to say `type: "item"`.
- **`MERGE` reaches every button.** Actions in a list's header, on an item,
  in a form's or detail's footer, a table's toolbar and a field's trailing
  slot are drawn through the renderer now, so a merge of `label`, `enabled`,
  `confirm` or `loading` finds their model — it used to answer *"MERGE target
  has no known model"* — and an application's own `action` handler draws
  them too. The summary span an item's `collapseSummaryId` produces carries
  `class="sui-text"` now, in both renderers, being the text node it stands
  for.

### Fixed

- **A stacked table's row buttons stay inside their card.** Under 640px a
  table with `stackOnMobile` shows one card per row, and the row's buttons
  stayed on one right-aligned line that did not wrap — with three or four of
  them the first ones ran out of the card on the left and could not be
  reached. They now wrap, right-aligned, with a gap between them.

## [0.4.2] - 2026-09-23

### Added

- **`UiDrawerGroup`: two drawers at one edge, and how they get on.** Left to
  themselves, two open drawers at the same edge lie over one another. A group
  says what happens instead — `share()`: the open ones divide the edge, side
  by side, and one minimized gives its room to the others; `stack()`: they lie
  on top of each other, the front one (`active`) shows its content, the others
  peek with their header bars and a click on a bar brings that drawer forward,
  reported through `onActiveChange` with `{id}` in the URL. The group owns
  edge, scope, mode and the strip's size (`size`, `minSize`, `maxSize`,
  `resizable`); a drawer inside keeps its title, icon, badge, content and
  state. Browser only for now — the server-side template and the JavaFX
  painter are still to come.
  Outside a group, a drawer the user opens at an edge where another is
  open sends that one to its handle: it would otherwise lie under the new
  one with its own handle hidden, unreachable.

- **A node type says how it appears in a snapshot.**
  `renderer.registerOutline(type, handler)` sits next to the painter for the
  same type: the handler reports the node's words, its rows, which of its
  children can be filled in or pressed, and any state only the screen knows
  (`ctx.value`, `ctx.attr`, `ctx.usable`). The walk stays in the snapshot, so
  a handler never has to reckon with `depth` or `maxChars`. The core types now
  describe themselves this way, and the markdown extension reports its
  `content` — a chat turn used to say that something had been written, not
  what. A type that registers nothing is still described by the general rules,
  so a page whose extension has not been installed loses detail, not presence.

- **The event bus can say what is on the screen, and be driven from outside.**
  The renderer now keeps the tree it drew and applies every patch to it, so
  `bus.snapshot({ root, depth, mode, maxChars })` can describe the page
  without parsing the DOM back into a model: an outline of titles, rows,
  fields with their *current* values and what can be pressed — or
  `mode: "full"` for the nodes as rendered. Values are read from the DOM, so a
  field that was typed into reads back what it says now; a password, a file
  or anything whose name reads like a token comes back as `omitted`, and
  `depth`/`maxChars` are kept with the cut marked `truncated`.
  `bus.perform({ fields, action, confirmed })` fills fields in and fires an
  action down the same path a click takes — same payload, same patch, same
  toast — and says why not when it does not (`unknown-action`, `disabled`,
  `no-trigger`, `cancelled`). An action with a `confirm` still asks unless the
  command says `confirmed: true`. `bus.id()` (also `data-sui-bus` on the root,
  plus `suiBuses()` / `suiBus(id)`) tells two buses on one page apart, and
  every change fires `sui-tree-changed` on the document. Nothing about
  transport is in the bus: an application wires the two methods to its own
  channel. The docs page is *Reading the screen*.

- **A menu in a form's button bar.** `UiAction.menu("ai", "AI", items…)`
  (a `UiActionMenu`, type `action-menu`) goes where a button goes and keeps
  the order it was added in, so a bar reads `Send · Attach · ✨ AI ▾ · Check`
  instead of six separate buttons. It looks like its neighbours (style, icon,
  label, a caret) and opens like a `UiMenuButton`. Its entries send the form's
  fields, whether the trigger names the form or, inside the bar, names
  nothing; the fields are collected by the form's id, not from where the
  fixed popover sits. A menu is never the form's native submit.
- **`UiMenuItem.heading("Quick actions")`**: a label over a run of menu
  entries, not an item.
- **Menus work from the keyboard.** Enter, Space or ↓ open a menu on its first
  entry and ↑ on its last. The arrows move and wrap past headings, dividers
  and disabled entries; Home and End jump to the ends; → and ← enter and
  leave a submenu; Esc closes and returns to the trigger; Tab closes and
  moves on. A menu with room on neither side of its trigger takes the larger
  side and scrolls, and a disabled menu entry is drawn disabled.
- **A rich-text editor whose toolbar stays put.** `UiField.richtext(…)
  .editorHeight("320px")` gives the whole editor, toolbar included, a fixed
  height, and `.fill()` makes it fill the height of its flex parent, such as
  a dialog body between a fixed header and fixed buttons. Either way the
  toolbar stays and only the text scrolls, so a reply to a long HTML mail no
  longer takes the formatting buttons out of reach. Without either the
  editor grows with its content as before. `editorHeight` must be a CSS
  length; anything else is refused on the server and ignored by the
  browser's renderer. Both renderers write the same markup.
- **`UiDrawer`: a panel that slides in from an edge and minimizes to a
  handle.** It comes from `TOP`, `BOTTOM`, `LEFT` or `RIGHT` and is `OPEN`,
  `MINIMIZED` (only a handle with title, icon and badge) or `CLOSED`. Its
  `size`, `minSize` and `maxSize` are CSS lengths, and it can be `resizable`
  at its inner edge. It belongs to the window (`VIEWPORT`) or to the nearest
  positioned container (`CONTAINER`: a dialog, or `sui-drawer-host`), and lies
  over the content (`OVERLAY`) or beside it (`PUSH`). It can have an X
  (`closable`, `onClose`), and `onStateChange` fires with `{state}` in its
  URL. Minimizing and opening again happen in the browser alone and never
  redraw the content, so a chat inside keeps its conversation and what was
  typed. A patch that replaces the drawer keeps the state the user chose
  unless it sets one. The keyboard works: the handle is a button, Esc inside
  minimizes, and the focus goes in on open and back to the handle on
  minimize. Several drawers can be open at once, and minimized handles at one
  edge line up. It follows the theme's tokens and `prefers-reduced-motion`,
  and a side drawer comes up from the bottom on a narrow screen.

- **The desktop paints the new elements.** In JavaFX, `UiAction.menu` is a
  `MenuButton` with the bar's button look, headings and dividers; its entries
  send the form they are in. `UiDrawer` works in both modes: `PUSH` in the
  layout, `OVERLAY` in a layer over the window or its container. Minimizing
  never repaints the content, and the state the user chose survives a
  replace. A plugin paints its own node type through
  `renderer.registerCustom(type, renderer)`, and without one the node is a
  placeholder naming the type. A `RICHTEXT` field honours `editorHeight` and
  `fill` and shows its text read-only. The new module
  `mc-semantic-ui-javafx-richtext` (`SuiFxRichText.install`) gives it a real
  editor (`HTMLEditor`) whose value is sanitised like everywhere else. The
  JavaFX demo has a "Mail composer" tab with all of it.

### Changed

- `.sui-richtext` is a flex column with `overflow: clip` instead of
  `overflow: hidden`: the corners are still rounded, but the box is no longer
  a scroll container. The selection frame of an image hides while the image
  is scrolled out of the editor's view.

## [0.4.1] - 2026-09-21

### Added

- **`UiCustom`: a plugin's node type without a Java class.** A widget that
  exists only as a browser renderer (`renderer.register("chat-widget", fn)` in
  its extension) is sent as
  `UiCustom.of("chat-widget").id("draft-chat").prop("session", sid)`, which
  goes out flat: `{"type":"chat-widget","id":"draft-chat","session":"…"}`. The
  standard fields work as on every node; a property cannot overwrite one, and
  the type must be lowercase-kebab and not a core type
  (`IllegalArgumentException`). Reading JSON, an unknown type becomes a
  `UiCustom` with the other fields as properties; known types read as before.
  In TypeScript, `UiCustom<T, P>` and `UiAnyNode` in `model.ts`.
- **A placeholder for a node type without a renderer.** The SPA used to dump
  such a node as JSON in a `<pre>`; it now renders
  `<div id class="sui-custom-missing" data-type>` and names the type once in
  the console. Server rendering writes the same element for a `UiCustom` with
  no `templates/sui/<type>.hbs`, and a template of that name renders it with
  its properties. The placeholder is redrawn with the real renderer once one
  is registered: by `installAll` after the installs, by the event bus after
  every change, and by `renderer.upgradePlaceholders(scope)`.
- **Icon sets in the asset registry.** A plugin declares its own icons as an
  asset of the new kind `icons` — an SVG sprite for every token starting with
  a prefix:

  ```json
  { "id": "brand-icons", "kind": "icons", "prefix": "brand-", "href": "/sui-ext/brand/brand-icons.svg" }
  ```

  `installAll(renderer, bus)` adds the sets before the first render
  (`renderer.addIconSprite(prefix, url)`, also `addIconSprite` in
  `renderers/icon.js`), and server-rendered pages resolve the same tokens to
  the same markup. With several sets the longest matching prefix wins; two
  sets for one prefix compete by `order`, then id, and `disabled` takes one
  off. Tokens no prefix matches still come from `/sui/icons.svg`. An icon from
  a set carries `sui-icon--set` and is drawn filled, so a symbol may use fixed
  colours or `fill="currentColor"`; the standard icons are unchanged. Java:
  `SuiAsset.icons(id, prefix, href)`, `SuiAssetRegistry.iconSprites(contextPath)`,
  `IconRenderer.setIconSets(…)`.
- **`getIconResolver()`** (and `IconRenderer.getResolver()`): a plugin wraps
  the active resolver instead of replacing it — `setIconResolver` still
  replaces everything, icon sets included, and so took every other plugin's
  icons with it.

### Fixed

- **A ticked checkbox is visible in clody again**: the theme's rule for every
  field input had put the surface colour back over the checked fill (a white
  tick on white) and rounded the box into a circle; radio buttons lost their
  dot the same way. amethyst, gipiti and sorbet had the same rule and the
  same fault. The rules now leave checkboxes and radios to sui.css, at the
  specificity they had, so text fields, textareas and selects look as before.
- **A rail fly-out says whose it is.** In a folded (`RAIL`) menu a group is
  only its icon, and its fly-out showed the children alone — three accounts
  with the same icon opened three identical lists of folders. The fly-out is
  now headed by the group's own label. The heading is shown only in a fly-out
  from the rail; the expanded menu, where the group's summary sits right above
  its children, is unchanged.

## [0.4.0] - 2026-09-21

### Security

- **`UiIFrame.sandbox("")` renders `sandbox=""`.** Both web renderers took
  the empty string for "not set" and left the attribute off, so the frame
  that asked for the strictest sandbox — no scripts, no forms, a unique
  origin — got none at all. Now any value that is set is rendered, the empty
  one included; only null leaves the frame unsandboxed. The JavaFX renderer
  already read it this way.
- **A RICHTEXT value is sanitised wherever it is rendered.** The field used
  to write its value into the page as it came — read-only and in the editor,
  in both renderers — and only cleaned what the user pasted, so HTML stored
  from any other source (an import, an API, an older client) ran its scripts
  and handlers for whoever looked at it. Every value now goes through the same
  allowlist as a paste first. The browser renderer uses `sanitizeRichText()`,
  the server templates `ai.mindconnect.ui.html.RichTextSanitizer` — one
  policy, held together by a shared set of test cases. Call
  `RichTextSanitizer.sanitize()` on what a form submits before you store it.
- **Links hidden behind control characters are refused.** The rich-text
  link check matched the scheme as written, so `jav<tab>ascript:` or a
  character reference spelling `javascript:` passed as a relative link — a
  browser strips tabs and control characters and decodes references before it
  reads the scheme. Both checks now read the URL the way a browser does, and
  the sanitiser writes back exactly the value it checked.
- **A `color` on a kanban lane or card, or a calendar event, must be a
  colour.** It was escaped but otherwise written into the element's style
  attribute as given, so `red;background:url(…)` added declarations of its
  own — a tracking request, an overlay across the page. Only colour syntax
  passes now (hex, a name, `rgb()`/`hsl()`, `var(--…)`); anything else is
  dropped. `ai.mindconnect.ui.html.CssColor` holds the rule.

### Added

- `SuiAssetsExport` writes `/sui/assets.js` as a file at build time, from
  the `assets.json` of every jar on the classpath — for a page no server
  stands behind. The module resolves its urls against its own location, so
  an exported copy works under any path. The widget demo installs its
  extensions this way.
- **An asset registry for extensions and plugins.** A jar declares the
  stylesheets and browser modules it brings in `META-INF/sui/assets.json`, a
  `SuiAssetContribution` bean does the same in code, and a marketplace adds
  and removes them at run time through `SuiAssetRegistry.register` /
  `unregister`. The registry resolves them — per id the highest `order`
  wins, a `disabled` winner takes the id off the page, a tie is resolved the
  same way every time and logged — and serves `GET /sui/assets` (JSON) and
  `GET /sui/assets.js`, whose `installAll(renderer, bus)` links the
  stylesheets and installs every extension in order, a failing one logged
  and skipped. Both carry an ETag that changes with every change, with
  `Cache-Control: no-cache`. Only paths on the same server are accepted.
  Server-rendered pages link the stylesheets in their head; `headTags()`
  does it for a host's own. Every extension of this project declares itself,
  so a host replaces its list of imports with
  `await installAll(renderer, bus)`.
- `UiCalendar.extras` — nodes of the page's own in the calendar's header,
  after the view switch: a "New event" button, a filter, a legend. Any node
  type, rendered by the renderer; `.extra(node)` adds one.

- `UiField.minutes(n)` on a `TIME` field — the times offered every `n`
  minutes (`minutes(15)` for quarter hours), and a value typed in between is
  rounded to the nearest one when the field changes. A step of five minutes
  or more puts a `<datalist>` of exactly those times on the input, which is
  what makes the browser's picker offer only them: its own minute list
  ignores `step`.

- `UiField.richtext(id, label, html)` — `FieldType.RICHTEXT`, formatted text.
  The value is an HTML string and comes back as a string under the field id,
  like a `TEXTAREA`'s; `asEditable()`, `asRequired()` and `placeholder()`
  work as usual. A toolbar offers bold, italic, underline, bulleted and
  numbered lists, link, quote and remove formatting; what is pasted is
  reduced to that same vocabulary on the client (no `<script>`, `<style>`,
  `on*` attributes or external CSS); an image on the clipboard — a
  screenshot, say — is embedded in the HTML as a `data:` URL, scaled to at
  most 1280px on its longer side; a click on an image shows a corner handle
  that resizes it (as `width`/`height` attributes), and dragging moves it. A `MERGE` of `value` replaces the
  content, focused or not. Read-only, the HTML is shown as formatted text.

- `UiField.time(id, label, value)` — `FieldType.TIME`, a time of day as
  `HH:mm` in the browser's own time picker (`<input type="time">`), with
  `min`, `max` and `step` (seconds) as on a date field. A `LocalTime` is
  accepted and written without seconds.

- `UiMenu.toggleIcon` — the glyph on a menu's own toggle, `menu` (the
  hamburger) when unset. A menu that folds to a rail beside its content is not
  the same gesture as a drawer over it, and `panel-left-close` says so where
  three stacked lines do not.

- A menu entry shows that it is busy. Clicking a `[data-href]` item — a
  sidebar link in an app shell, say — now marks it `is-loading` until its page
  has arrived, the way a button is marked while its trigger runs; a page that
  takes a while gave no sign that the click had landed. `UiMenuItem.loading`
  (inherited from `UiAction`, now honoured by the menu renderers) sets the
  same state from the server. In the menu the spinner takes the icon's place
  rather than being prepended, so nothing shifts and the rail still shows it.

- **A kanban board**, in a new module `mc-semantic-ui-ext-kanban`: `kanban`
  (`UiKanban`) holds `kanban-lane`s of `kanban-card`s. In the browser a card is
  dragged to another lane, or to another place in its own, and the board fires
  its `onMove` trigger with `{card}`, `{from}`, `{to}` and `{index}` filled in
  wherever its URL carries them — the substitution a table applies to `{id}`,
  done at drop time. A lane can carry a `limit` (shown beside its count, and no
  drop lands once it is reached) or be `locked`; a card can be `locked`, carry
  a `badge`, `tags`, a `description` and an accent `color`, and reacts to
  `onClick` like any node. Lanes and cards are nodes with ids, so a patch can
  address one of them. Rendered server-side as well, from three templates held
  to the browser painter's bytes by a parity test; the browser bundle adds the
  dragging, through `install(renderer, { bus })`.

- **A calendar**, in a new module `mc-semantic-ui-ext-calendar`: `calendar`
  (`UiCalendar`) shows a month, a week or a day of `calendar-event`s. Previous,
  next, today and the view switch are trigger links with `{date}` and `{view}`
  filled into the `onNavigate` URL at render time, so they work with
  JavaScript off; a click on a day or an hour fires `onSelect` with `{date}`
  and `{hour}`, through the browser bundle (`install(renderer, { bus })`). An
  event is all-day when its `start` has no time, and may span days; a timed
  one sits in its hour of the day and week views. The words shown come from
  `labels` — `labels(Locale)` fills the names from `java.time` — and `today`
  travels in the model, so the server and the browser draw the same bytes: one
  painter in Java, one in TypeScript, held together by a parity test over all
  three views.

### Changed

- A `calendar` moves without a server: previous, next, today and the view
  switch re-render it from the model it was drawn from, so a calendar with no
  `onNavigate` still navigates, and one whose server answers with nothing
  still shows the period asked for. The trigger, when there is one, fires
  after the re-render as before. `onSelect` fills `{date}`, `{hour}` and the
  new `{time}` wherever the trigger carries them, an inline patch included,
  and `updateCalendar(id, mutate)` lets the page change a drawn calendar —
  together, a "new event" dialog needs no server.

### Fixed

- A calendar handed a day that does not exist (`2026-02-30`) showed it as
  the day the browser rolled it over to, while the server fell back to today;
  both now fall back to today.
- A kanban card whose drag was cancelled while a patch re-rendered the lane
  around it stayed where the pointer had left it, with an error in the
  console; it goes back to its lane.
- An image pasted into a RICHTEXT field that needs no scaling goes in as it
  is: an animated GIF keeps its animation, a transparent one its
  transparency. A larger one is scaled to PNG unless it was a JPEG.
- A RICHTEXT field no longer leaves a window listener behind each time its
  form is re-rendered, and a calendar no longer keeps a copy of every model
  it ever drew: it moves between periods through the renderer's own model and
  a REPLACE, so focus inside it survives a click on Next.

- `UiAppShell` no longer leaves a headerless shell with no way to fold its
  menu. The shell switched the menu's own toggle off unconditionally, on the
  grounds of "one burger, not two" — but with no header there is no second
  burger, so a shell that renders its title in the content (as the chat does)
  had none at all. The toggle is now silenced only when there is a header to
  carry one instead.

- A menu folded to a rail no longer shifts its icons. `.sui-menu--rail`
  centred every link's contents, so folding moved the whole icon column four
  pixels sideways — the panel looked like it wobbled rather than closed. Rail
  links and the rail head now start at the same left edge the expanded menu
  uses, which is what the fly-out rule beside them has always done.

## [0.3.4] - 2026-09-17

### Added

- **CSRF tokens go out without wiring.** The `SuiEventBus` now sends the
  page's CSRF token on every `POST`, `PUT`, `PATCH` and `DELETE` to its own
  origin — from the `_csrf` / `_csrf_header` meta tags, or else the
  `XSRF-TOKEN` cookie as `X-XSRF-TOKEN` — whatever fetcher it was given. A page
  without a token sends what it always did; `setCsrf(false)` turns it off,
  `setCsrf({ cookieName, headerName })` renames. Server-rendered pages get the
  meta tags when Spring Security put a token on the request (no dependency on
  Spring Security), and their plain POST forms a hidden `_csrf` field. The
  editor's save carries the token too. `withCsrf` wraps your own `fetch`.

## [0.3.3] - 2026-09-17

### Added

- **Five more themes.** `sui-compact.css` (the default, tighter), `sui-clody.css`
  (warm, one plane), `sui-gipiti.css` (neutral, two planes), `sui-sorbet.css`
  (pastels) and `sui-amethyst.css` (violet on a dark ground) ship next to
  `sui-dark.css`. Like dark, each is an overlay on `sui.css` that acts only
  while `sui-theme-<name>` is on `<html>`, so an app loads them once and
  switches with a class. Server-rendered pages accept the new names in
  `THEME_ATTRIBUTE`. A theme that makes the sidebar transparent keeps a solid
  ground once the menu floats as a drawer, so the page no longer shows through.
- **A theme picker.** `installThemeSwitch()` puts a palette button in the
  `UiHeader` that switches among `SUI_THEMES` (or a list you pass) and
  remembers the choice in `localStorage`; `applyTheme` and `currentTheme` give
  the same state to your own controls. `theme-boot.js`, a classic script for
  `<head>`, puts the remembered theme on before the first paint and takes
  `?theme=` from the address. See the new Themes page in the docs.

### Fixed

- **List rows wrap instead of overlapping.** When a `UiList` row is too narrow
  for its text and its actions side by side — a phone, a sidebar, a dialog —
  the actions now move onto their own line under the text, and wrap among
  themselves if even that is too narrow. Before, the buttons kept their width
  and squeezed the text column to a sliver, so a rich label (an icon, a badge)
  ran underneath them. The text column claims 20rem before it shares a line;
  no breakpoint, the row's own width decides. A row without actions no longer
  reserves the gutter for them.

## [0.3.2] - 2026-09-12

### Added

- **Hidden form fields.** `UiField.hidden(id, value)` (`fieldType: "HIDDEN"`)
  submits a value with its form without showing anything — a record id, a
  version, context the server needs back. It renders as a bare
  `<input type="hidden">` in SSR and the SPA, takes no room in JavaFX, always
  submits regardless of `editable`, and gets no row in a `detail`.
- **Radio buttons and checkbox groups.** `UiField.select(...).asRadio()` shows
  a `SELECT` as radio buttons, `UiField.multiselect(...).asCheckboxes()` a
  `MULTISELECT` as checkboxes (`expanded: true`). The submitted value keeps its
  shape — one string, or a list of strings. A radio group with no matching
  `value` has nothing chosen and submits `null`, where a dropdown in the
  browser would fall back to its first option. `.orderable()` adds move-up/down
  buttons to the checked options and submits the list in the order shown, for
  rankings such as fallback models; the buttons need the SPA EventBus or
  JavaFX. SSR, the SPA and JavaFX render the same options in the same order
  with the same ones checked.

### Changed

- **Dropdowns pick their selected options by the same rule on every
  renderer.** SSR, the SPA and JavaFX used to disagree on edge cases, so a page
  could change its selection when the SPA re-rendered it. Now, for `SELECT` and
  `MULTISELECT`: `value` is compared as JavaScript prints it (`0` selects `"0"`,
  `2.0` selects `"2"`, `false` selects `"false"`); `null` selects nothing, not
  an option whose value is `""`; a comma-separated `MULTISELECT` value is split
  and trimmed everywhere — including the JavaFX list box, which used to look
  for one option named `"a,b"` — and a trailing comma counts as an empty value;
  a Java array works like a list; a `null` entry in `options` is skipped.

### Fixed

- **`.hidden()`, `.blank()` and `cssClass` work on a field.** The field
  wrapper dropped the node's css classes in SSR and the SPA, so a field hidden
  with `.hidden()` stayed on screen (JavaFX already hid it).
- **The visual editor offers `PASSWORD` as a field type.** It was missing from
  the editor's `fieldType` list.
- **The SBB theme honours `.hidden()` and `.blank()`.** The theme replaces
  `sui.css` and had no rule for the markers, so hidden or blanked nodes of any
  kind stayed visible under it.
- **Checkboxes and radios keep their native size under the SBB theme.** The
  theme's input rule stretched a BOOLEAN field's checkbox to the full width of
  the form.
- **A button that replaces itself via a patch shows its new label.** Clicking
  a button whose response REPLACEs it — a toggle flipping "Add" to "Remove",
  say — used to leave the old label and icon in place under the new
  attributes, so the button read as the opposite of what its next click would
  do. In Chromium a clicked button keeps focus, and the morph skipped the
  content of whatever element had focus. Only a control the user is typing
  into or choosing in — a text-like input, textarea, select or contenteditable
  — is protected from a re-render now.
- **Submenus can be reached when the menu is collapsed to a rail.** In an app
  shell the icon rail scrolls, and a scrolling container clipped the fly-outs
  (and the leaf tooltips) that stick out of it — hovering a group showed
  nothing, so its items could not be reached. A closed group did not render
  its items at all, and the fly-out only ever opened on hover. With the event
  bus, fly-outs and tooltips are now placed beside the rail with
  `position: fixed`, open on hover, keyboard focus and tap (a tap on the group
  no longer folds it), close on leave, Escape or a click elsewhere, and stay on
  screen near the bottom of the window. A page rendered without the bus lets
  the rail overflow instead, so the fly-outs are at least not clipped.
  `wireRailFlyouts(root)` does the wiring for apps that render without a bus.
- **A `MERGE` patch keeps what the user has entered.** The client re-renders a
  merged node from the model of its last render, so a merge that only set a
  `formError` or a field's `validationError` put every input the user had
  typed, ticked or selected since back to the server's old value — the form
  emptied itself while complaining about its content. The current input is
  now read first and kept, unless the merge sets the field's `value` or
  replaces the fields. A merge addressed to a single field inside a form also
  works now; before, those fields were never indexed, and the merge only
  logged "no known model".

## [0.3.1] - 2026-09-09

### Fixed

- **A responsive menu closes when the window gets narrow.** It used to keep
  whatever state it had at load — "expanded", for a window that started wide —
  while the stylesheet switched it to a drawer at the breakpoint. The result
  was the drawer lying open across the page with nothing to close it but the
  burger. The breakpoint is now watched, so narrowing the window closes the
  drawer and widening it restores the sidebar. A choice saved on the desktop
  is treated as a desktop choice: on a narrow screen the drawer always starts
  closed, and the choice is neither applied there nor overwritten.

- **A dead stream no longer blocks its own reconnect.** A page that lists a
  stream in `activeStreams` is attached to it again even when the client still
  holds a finished or errored handle for that channel. Such a handle stays in
  the registry for a five-second grace period, and `SuiEventBus` used to take
  it for a live connection and decline the reconnect — so an application that
  re-fetched its page as soon as the server was reachable again (within those
  five seconds) ended up with a page that showed the stream and heard nothing
  from it until a reload. Applications that wait longer, or re-fetch on a
  click, were never affected. The reconnect now also registers its handle
  before the request goes out — a quiet stream may not answer until its first
  heartbeat, and two page renders in that window used to open two connections
  to the same channel, one of them untracked for good.

- **One shown stream costs one connection.** A browser grants six connections
  per host, and `SuiEventBus` used to spend them freely: a stream stayed open
  after its page was left, so a tab that had visited four chats held four; a
  message's POST stream took over its channel's registry slot without closing
  the GET connection that was there, so every message left one more behind;
  and a stream that ended took the registry entry of whichever stream had
  replaced it. Now a stream whose page is gone is closed, running or not
  (the page that shows it again names it in `activeStreams`, and the
  server's resume URL replays what was missed), a replaced connection is
  aborted, and a stream removes only its own entry. A detached stream no
  longer buffers what it produces for the page's return, and no longer
  reaches `completed` while away — an application that wants to tell the
  user an answer is ready elsewhere does so over a channel of its own. A server's comment lines
  (`:hb`) are no longer dispatched as `message` events either — they used to
  promote a quiet stream to `running` on every heartbeat, which is what an
  application's status surface saw. What decides which streams a page shows
  is now the page itself — the list in `activeStreams` — and no longer a
  look-up of the stream's target element in the DOM. That look-up was wrong
  at the one moment it mattered: under a view transition the browser swaps
  the DOM a frame after `mount()` returns, so the bus found the page on its
  way out, kept its stream and dropped the wrong one, and every navigation
  left one connection behind. Name every stream a page shows. The same
  timing used to lose events: one that arrived in the frame between a page
  being announced and drawn went into the old DOM and vanished with it. An
  event whose target is not drawn yet now waits on its stream and lands, in
  order, as soon as the target is there.

## [0.3.0] - 2026-09-01

### Added

- **Applications decide what a live stream looks like.** `onStreamStateChange`
  publishes the stream registry whenever it changes — a stream opened, closed,
  changed state, or had its page mounted or unmounted. Listen for state rather
  than for events: a stream also changes meaning when its page goes away, which
  no SSE event announces. The listener fires once on registration, so it does
  not start out blind.

- **`UiPage.ActiveStream.returnLabel`** lets a page name its own destination —
  a session title, a document name — for status surfaces that link back to it.

- **A stream can be open without being busy.** `StreamHandle.state` gained
  `"idle"`. A stream opened per session rather than per unit of work is open
  almost all the time, so "a socket exists" stopped being a usable stand-in for
  "something is running". A reconnect starts idle, the first event promotes it,
  and `done` returns it to idle; a POST stream still starts as running, because
  there the request itself is the work.

### Removed

- **The framework no longer draws the stream status toast.** It built its own
  `#sui-stream-status-toast` on the body and shipped `stream.running`,
  `stream.answerReady` and `stream.openChat` — a layer that moves bytes cannot
  know it is carrying a *chat*. Rendering, wording and dismissal now belong to
  the application; use `onStreamStateChange` to drive whatever surface you
  want. The `.sui-stream-status` styles went with it.

  **Breaking:** an application that relied on the framework-drawn toast loses
  it silently on upgrade, along with any translation it had set for those three
  keys. Reaping is unaffected — a finished stream is still closed and dropped
  from the registry after a grace period, now independently of any rendering.

## [0.2.2] - 2026-09-01

### Added

- **A button can name the method it calls.** `UiActions.trigger(on(X.class).delete(id))`
  derives a trigger's path and HTTP verb from the handler's own
  `@RequestMapping`, so a component no longer spells the URL out as a string.
  The compiler then checks the arguments, renaming a handler updates its
  callers, and "go to definition" lands on the code that runs.

  `streaming(...)` is the SSE variant, and `ROW_ID` is a sentinel for the
  `{id}` a `UiTable` row action leaves for the client to fill. Values are
  URL-encoded on the way out — something every caller writing URLs by hand had
  to remember for itself.

  Actions only. Page addresses are bookmarked, linked and read by people, so
  they stay literal. Spring MVC stays an optional dependency: nothing else in
  the model needs it.


## [0.2.1] - 2026-09-01

### Added

- **`UiPage` says what Java sends.** The last divergence the mirror test was
  holding: Java models a page as a `UiNode` subtype, so Jackson writes
  `{"type":"page", …}` and, when they are set, the fields every node has.
  TypeScript described a plain envelope with none of that, so a consumer could
  not name `type` on a value that always carries it.

  Java is the wire format's source of truth, so the mirror follows: `type` is
  there, and `id`, `title`, `cssClass`, `display` and the six triggers are
  optional exactly as they are in Java. The drift inventory is empty now.

  **`type: "page"` is required**, because a server always sends it — code that
  builds a `UiPage` by hand in TypeScript has to add it.

  `UiPage` deliberately does *not* join the `UiNode` union. Neither renderer
  dispatches a page as a node: the bus unwraps it in `applyPage`, the server has
  its own `renderPage` entry point, and no `page` handler is registered in
  either. Putting it in the union would promise something that falls through to
  the unknown-type dump.

- **The extensions and the editor are npm packages too.**
  `@mindconnect-ai/mc-semantic-ui-ext-chart`, `-diagram`, `-json`, `-markdown`
  and `@mindconnect-ai/mc-sui-editor`, cut from the same commit and carrying
  the same version as the core they paint for.

  All four extensions are now **import-free**: nothing to resolve, so one file
  works from a CDN, from under a path prefix, from a bundler, and straight off
  a Spring app with no import map. `json` and `markdown` used to import
  `escapeHtml` from an absolute `/sui/renderer.js`, which resolves against the
  origin rather than the app — the reason those two were the only ones missing
  from the docs site, where the core lives under a path prefix. They inline it
  now, as `chart` and `diagram` already did.

  The editor does import the renderer at run time, because it builds one for
  its preview pane, so it names the package instead of a path. A bundler
  resolves that itself and jsDelivr's `/+esm` rewrites it; a page serving the
  file raw declares an import map, which the bundled `editor.html` and the
  standalone app now do.

  Consequences worth knowing: the editor no longer carries a checked-in copy of
  the core's `.d.ts` under `src/main/sui/`, and the Maven step that staged it is
  gone — types come from the package. Extensions declare the core as a peer
  dependency at the exact version, so a mismatched pair is an install warning
  rather than a puzzling runtime failure.

- **The client is an npm package.** `@mindconnect-ai/mc-semantic-ui-core` carries
  the compiled renderer, its type declarations, the three stylesheets and the
  icon sprite, so a Vite or webpack project can `npm install` it instead of
  copying files out of a JAR:

  ```ts
  import { SuiRenderer, installDefaultHandlers } from "@mindconnect-ai/mc-semantic-ui-core";
  import { SuiEventBus } from "@mindconnect-ai/mc-semantic-ui-core/eventbus";
  import "@mindconnect-ai/mc-semantic-ui-core/sui.css";
  ```

  Nothing changes for a Spring consumer: the JAR still serves the same client
  at `/sui/*`. It is now literally the same client — both channels ship the one
  folder the build assembles, so they cannot drift apart, which matters because
  SSR and SPA markup have to match. The npm version tracks the Maven version
  exactly, cut from the same commit.

  The release workflow publishes it alongside the Maven artifacts, so the
  version you find on npm and the one on Central are cut from the same commit.

- **A detail, a form and a section can carry a header icon**, as a table and a
  list already could. They had none at all — no field in the model, and neither
  renderer drew one — so setting an icon on a form looked like a rendering bug
  rather than an absent feature, especially next to siblings that managed it.
  `UiDetail.icon("info")`, `UiForm.icon("pencil")` and
  `UiSection.icon("settings")`, drawn before the title in both the SPA and the
  SSR output. A section's *tabs* could already carry icons; its own heading
  could not.

- **The TypeScript model names the fields Java actually sends.** Nine node
  interfaces were missing what every `UiNode` carries — `title`, `display`, and
  on `UiIcon` the six event triggers — plus `cssClass` on `UiAction` and
  `UiField`, and `style` / `appearance` / `loading` on `UiMenuItem`, which in
  Java inherits them from `UiAction`. A server sent them, the declarations said
  they did not exist, and a consumer naming one got a compile error for a field
  that was right there in the JSON.

  Purely additive and all optional, so nothing that compiled before stops
  compiling. `id` deliberately stays optional where it already was — making
  these extend `UiNodeBase` would have tightened it and broken callers that
  build a text or a row without one.

  One divergence is left and is recorded in the mirror test rather than
  papered over: Java models `UiPage` as a `UiNode` subtype with the
  discriminator `"page"`, TypeScript as a plain envelope with none. Which of
  the two is right is a question about the wire format.

### Fixed

- **A server-rendered dialog can be closed again.** On a hybrid page the server
  sends the dialog host as part of the markup, and the bus wired its listeners
  only when it had created that element itself. Finding one already there, it
  left it alone — so a dialog the server had opened could not be dismissed, its
  × did nothing, and no control inside it responded. It is now wired whether it
  was found or made. Anyone rendering `UiPage.dialogs` server-side has been
  living with an unclosable modal; a purely client-driven page was never
  affected, because there the bus builds the host itself.

- **The app shell scrolls its content again, not the window.** `.sui-shell`
  said `min-height: 100dvh`, which fills the window but lets the shell grow
  past it as soon as the content is taller. Then the *window* scrolled and
  carried the header and the menu off the top — while the shell's own
  `overflow: hidden` on the body and `overflow: auto` on the content pane sat
  waiting for a height to push against. They only engage once something bounds
  the shell, so every page that did not cap it for itself scrolled the wrong
  element, and the ones that behaved did so because they had capped it
  themselves.

  Measured on a shell with forty rows in a 285px window: the shell was 2058px
  tall, the document scrolled, and the header ended at −1772px. It is now 285px,
  the document does not scroll, the content pane does, and the header stays at
  0. `.sui-shell--fit`, the embedded variant, keeps its freedom to be taller
  than the window.

- **A floating menu looks like it floats.** `.sui-shell-body > .sui-menu`
  flattens the menu into the shell — no radius, no shadow — which is right
  while it pushes the content aside. It also outranked the elevation that
  `.sui-menu--responsive` sets for the mobile drawer: two classes against one,
  and a media query adds no specificity, so the shadow was reset before it ever
  landed and the drawer read as pasted onto the page rather than lying over it.
  Both the overlay and the responsive drawer now state their ground and their
  elevation where it wins by order rather than by weight.


## [0.2.0] - 2026-08-29

### Added

- **The two patch operations that add and remove an element now animate.**
  `APPEND` fades its new elements in with a small lift; `REMOVE` fades its
  target out and collapses the space it held before dropping it, so a row
  leaving a list no longer blinks out from under the ones below it. The
  renderer sets `.sui-enter` and `.sui-leave`, and `sui.css` decides what they
  look like — restyle either without touching the renderer, or turn the whole
  thing off with `renderer.animatePatches = false`.

  `REPLACE` and `MERGE` deliberately do **not** animate: they are the
  streaming path, and a chat turn replaces the same node once per token.

- **Disclosures open and close instead of snapping.** Activity summaries,
  collapsible sections and tree nodes animate their height, via
  `::details-content` and `interpolate-size`. Where a browser has neither, the
  rule is ignored and they snap exactly as before — no feature query needed.
  Menu-button popovers are deliberately left out: their content is positioned,
  and clipping it to an animated height would break it.

- **Dialogs leave the way they arrive.** A dialog dropped in with a small
  fall; now it falls back out instead of vanishing between frames. Closing by
  backdrop click or × goes through the same path as a close the server
  ordered — the event bus now removes the host through the renderer's new
  `removeAnimated()` rather than deleting it outright — so the two look the
  same.

- **Navigation cross-fades where the browser supports it.** Mounting a page
  and filling a slot — an app shell's content area — go through the View
  Transition API, so a screen change is a fade rather than a jump. Nothing
  else does: `APPEND` and `REMOVE` have their own animation, and a `REPLACE`
  that is not a slot is very often a component redrawing itself once per
  streaming token. Turn it off with `renderer.viewTransitions = false`;
  browsers without the API are unaffected. Name a region with
  `view-transition-name` to animate it as its own pair — that is how a header
  stays put while the content under it changes.

- **Motion is themable.** Durations and easings are custom properties now
  (`--sui-duration-fast|base|slow`, `--sui-ease-standard|decelerate`) and every
  transition in `sui.css` is timed by them, so a theme can set a tempo the way
  it sets a palette. Looping indicators keep their own timing on purpose — a
  spinner that stopped would read as "finished".

- **`MERGE` patch operation** — change the fields you name and leave the rest
  alone, instead of resending a whole node to flip one flag:

  ```java
  UiPatch.Operation.hide("filters")                 // and show("filters")
  UiPatch.Operation.merge("save", Map.of("enabled", false, "label", "Saving…"))
  ```

  An explicit `null` clears a field rather than being ignored, so a state can be
  turned off as well as on. The merge is shallow: a named field is replaced
  whole.
- **A hybrid page carries its own model**, in a `<script type="application/json">`
  at the end of the body, so a `MERGE` works on a page the client never
  rendered. Only pages served with a SPA bootstrap carry it.
- **[Patches & visibility](https://mindconnect-ai.github.io/mc-semantic-ui/docs/semantic-ui/patches)**
  in the documentation — the five operations, what `MERGE` is for and is not,
  the two ways to hide something, and where a merge finds the rest of the node
  on each of the three delivery modes.
- **`mc-sui-merge-demo`** — a page to poke at for the above. Hide and show a
  panel, toggle a button's own label and style, and read what each click
  actually put on the wire beside the `REPLACE` that would have done the same
  thing. Served as a hybrid page, so it exercises the embedded model too. An
  application rather than a library: it is in the repository, not on Maven
  Central.

- **Spacing and type are on a scale.** `--sui-space-*` (a 4px grid with one
  half-step) and `--sui-text-*` (six steps), and the rules that set the
  layout's rhythm — page, list rows, table cells, fields, buttons, menu,
  tabs, dialog — now use them. The sheet had 25 distinct spacing values, 16
  of them off any grid, and 12 font sizes from 9px to 24px; a theme that
  wanted to be denser had to override component by component, and a new
  component had nothing to pick from.

  Snapping to the grid moved values by at most 2px each, which makes rows
  about 5px shorter than before. Measured across three pages, no element
  changed width or horizontal position by more than 4px.

  This is a first pass over the declarations that form the rhythm, not the
  whole sheet: 15 of 127 spacing declarations are on the scale so far. The
  rest are one-off insets and fixed control sizes, which mostly should stay
  literal — but some are simply not migrated yet.

### Changed

- **`prefers-reduced-motion` is honoured everywhere, from one place.** The two
  partial blocks are replaced by a single one that flattens the duration
  variables, so it covers every transition in the sheet — including ones added
  later. The renderer also skips the patch animations outright under reduced
  motion, and in a hidden tab, where the browser would not run them anyway.

### Fixed

- **Animation no longer breaks the renderer outside a browser.** Deciding
  whether to animate is the one thing here that has to ask about its
  environment, and the question was asked in a way that assumed the answer: the
  gate read `window.matchMedia` without checking there was a `window`, so a
  patch applied from a Node backend died with a `ReferenceError` instead of
  applying. It now asks for a real browser positively, and anything else
  simply does not animate.

- **A `MERGE` on a table row destroyed the row.** The table's patch handling
  knew `REPLACE`, `APPEND` and `REMOVE`, so a merge fell through to the generic
  path — which renders a row on its own, and a row outside a table is a
  key/value list by design. The `<tr>` was swapped for a `<dl>` and the cells
  went with it, while the table's own model kept the old row and reverted the
  merge on the next patch. A merge inside a table now goes through that model,
  the way a replace does.
- **A class name that merely contained a visibility marker was mangled.**
  `display` is the source of truth for visibility, so the marker it folds into
  `cssClass` is stripped before being derived again — but by substring, not by
  whole class. `sui-hidden-x` came out as `-x` and the node lost its styling,
  on the server and in the browser both.
- **JavaFX refused a merge naming a field the target does not have.** The SPA
  ignores it; JavaFX went through Jackson, which fails an unknown property by
  default, and dropped the whole merge. One patch has to mean the same thing on
  both renderers, so JavaFX ignores it too — and says so.
- **A standalone action was inert on a hybrid page.** An action that is not
  already inside a `UiForm` renders JS-free as a `<form>` wrapping a
  `<button type="submit">`, with the trigger on the form — where a browser
  without JS needs it. But the click lands on the button, and the bus looked
  for a trigger only there: it found none and returned, having already
  cancelled the native submit. So the button did nothing at all, and said
  nothing about it. It now reads the trigger off that wrapper. Only that
  wrapper — a button inside a clickable row still keeps its own behaviour.
- **`display` works client-side on the web.** `cls()` read only `cssClass`,
  while the server folds `display` into it — so setting or clearing `display`
  from the client changed a field no client-side renderer looked at.

- **JavaFX: a patch inside a tab or a scroll pane no longer collapses the
  page.** Deleting a row, or anything else that patched a node sitting in a
  JavaFX *control* rather than a pane, swapped the node inside the control's
  private skin container and left the control itself still pointing at the
  node that had been taken out. The replacement got none of what the control
  does for its content — a `ScrollPane` stretches only the node its `content`
  property names — so the panel shrank to its bare minimum and every label in
  it turned into an ellipsis. Patches now find the slot a node actually
  occupies: a tab's panel, a scroll pane's content, a collapsible's body, or a
  pane's child list.
- **JavaFX: `APPEND` and `CLEAR` reach through a `scrollpane`.** Appending to
  one means appending to what it scrolls, which is how a chat adds a message
  to its transcript; before, the operation was silently dropped.
- **JavaFX: a dialog looks like the app it came out of.** A dialog is its own
  scene, and a scene starts from the bare JavaFX theme; it inherited only what
  the owner had put on its *scene*, which for an app that styles its root — the
  documented way, and what `SuiFxOverlay` itself does — is nothing. Tabs and
  buttons in a dialog came up unstyled. The palette is now installed outright,
  and the owner's root stylesheets are adopted as well.
- **JavaFX: `DOWNLOAD` saves a file you can find.** It wrote the bytes to a
  randomly named temp file and logged the path, which from the clicking end is
  indistinguishable from nothing happening. The name now comes from
  `Content-Disposition`, or the url if the server said nothing — the same
  two-step the browser renderer makes — and the default handler asks where to
  put the file instead of logging. `setDownloadHandler` still overrides it.
- **JavaFX: markdown tables are tables.** Tables are a GitHub extension rather
  than CommonMark, and the parser was built without it — so the desktop was the
  one renderer of the three that showed a table as the row of pipes it is
  written as. `markdown` now parses GFM tables and paints them as a grid, with
  header cells, per-column alignment and inline markup inside a cell.
- **JavaFX: a table is as tall as its rows.** A `TableView`'s preferred height
  is a flat 400px whatever it holds, so a table of one attached file came up as
  a row of data over a lawn of empty grid.
- **JavaFX: a row action's label is not clipped.** The width of the row-action
  column was a fixed guess, and "Remove" came out as "R…". The column now grows
  to what its buttons actually measure, and a button is never narrower than its
  own label.

- **Pages stop disagreeing with each other.** A section's own `<h2>` had no
  rule at all, so it fell through to the browser's default — 22.5px at weight
  700 on screens whose every other title is 17px at 600, which is why the
  vector-store and file pages looked like a different app. Table rows had a
  different horizontal padding from list rows (16px against 20px), so a page
  built on a table sat at a different rhythm from one built on a list. Both
  are on the shared step now, and every container's title comes from the same
  one.

- **A table's row name weighs the same as a list's.** A link in a table cell
  is the row's name, exactly as `.sui-list-item-label` is in a list, and it
  was rendering a weight lighter — which is why workflow names looked thinner
  than agent names for no reason anyone could point at. Column headings also
  stop wrapping: one row of labels rather than two of ragged fragments.

- **The column heading stops being a band.** A filled strip in `surface-alt`
  with square corners inside a rounded card cut the card's own radius off at
  the top, which is what made it read as something stuck on rather than part
  of the table. It is the card's surface now, separated by the same hairline
  as every row, with the outer cells carrying the corners — and it is the
  same size as the cells under it, where it used to be two steps smaller. A
  label printed smaller than the thing it labels reads as a footnote.

- **Field-group titles are sentence case.** Uppercase at 12px in bold was the
  loudest quiet thing in the sheet, and capitals cost the word shapes that
  make a small label readable at a glance.

- **An empty menu head no longer reserves 40px.** An app shell whose menu has
  no title, and whose collapse toggle lives in the page header instead, still
  rendered the head — empty, and still full height. With the menu's own
  padding that was 52px of nothing between the header and the first nav item,
  on every screen. It is 8px now.

- **The content area is flush, and the sidebar is 200px.** The content used
  to sit in 20px of its own padding, so the page ended in a band of nothing
  on all four sides and the card floated in the frame instead of being it.
  The sidebar reserved 240px for labels nobody has — with "Vector Stores" as
  the longest, the text ended 17px short of its own edge, and the content's
  padding added more: 37px of nothing between the navigation and what it
  navigates to.

- **List rows line up.** A row's height follows its description, and the
  actions were centred in it — so the buttons sat 11, 21 or 31px below the
  title depending on how long that description happened to be, next to a
  badge that was top-aligned and therefore disagreed with them. They are
  aligned to the start now, which puts the action group's centre exactly on
  the title's centre in every row: measured across a ten-row list, the spread
  goes from 20px to 0. The row also gained a 24px gutter, because the
  description used to run to within 2px of the first button — not an overlap,
  but close enough to read as one — and the actions no longer shrink when the
  text is long.

## [0.1.4] - 2026-08-29

### Added

- **The JavaFX renderer draws the whole vocabulary.** `scrollpane` and `icon`
  join the core renderer; `app-shell`, `header` and `iframe` arrive in
  `mc-semantic-ui-javafx-shell`, kept separate because `iframe` is a `WebView`
  and `javafx-web` carries a WebKit build per platform.
- **Icons on the desktop**, rebuilt from the same `icons.svg` the browser
  loads — all 2037 Lucide symbols, so a token means the same glyph in every
  renderer. Every model type that carries an icon token now shows it.
- **`markdown` and `json-viewer` on the desktop**, as
  `mc-semantic-ui-javafx-markdown` and `mc-semantic-ui-javafx-json`. Markdown
  is walked into real controls rather than an embedded browser.

- **`SuiFxEventBus` applies a `UiPage`** — which is what made
  `UiTrigger.go(href)` work on the desktop at all.
- **`STREAM` reads Server-Sent Events** on JavaFX, so an agent's patches paint
  as they arrive. A page's `activeStreams` reconnect on their own.
- **`mc-sui-javafx-browser`** — a browser for `UiNode` servers: type a url and
  whatever comes back is painted. Useful for checking that a screen the SPA
  drives comes up the same on the desktop. An application rather than a
  library: it is in the repository, not on Maven Central.
- **`suiI18n`**, a message catalog for the runtime's own chrome strings, with
  English and German built in and the locale following `<html lang>`.

### Changed

- **`app-shell` and `header` are part of `mc-semantic-ui-javafx`.** They are a
  screen's frame, so the renderer draws them without anything being installed.
  What was `mc-semantic-ui-javafx-shell` is now
  `mc-semantic-ui-javafx-iframe` and holds `iframe` alone — the one node type
  that needs `javafx-web`, and the only reason a separate artifact was ever
  worth it. `SuiFxShell.install` becomes `SuiFxIFrame.install`. Nothing was
  published under the old name.

### Fixed

- **The runtime's own strings are English.** A few German ones had survived in
  the client's chrome; they are translated, and `suiI18n` is how a host
  puts a language back.
- **Relative urls resolve** against the page they arrived on. A server writes
  `/admin/tools` and `/img/logo.svg`; on the desktop every such link was dead.
- **The JavaFX palette resolves when the overlay is not the scene root.** It
  was declared on `.root`, which JavaFX stamps on the scene root and nowhere
  else — so an embedded overlay saw none of it and every colour in the
  stylesheet fell back to its own name.
- **Row-action and pager triggers substitute their placeholders.** `{id}` and
  `{page}` went out in the url as written, so those buttons requested paths
  that do not exist.
- **An empty string counts as absent**, as it does in the TS renderers. A
  server sending `"title": ""` drew a blank strip the browser never showed.
- **A section whose entries are all unnamed stacks** instead of becoming tabs —
  the shape a chat page sends, where tabs hid two thirds of the screen.
- Tab panels paint in the surface colour; a wide table scrolls sideways rather
  than squeezing its row actions off-screen; `headerExtra` is drawn, without
  which a page offered no way to filter; and the detail grid keeps its term
  column, which had collapsed so far that every field name read `...`.
- **A JavaFX repaint no longer throws away what the user was doing.** Focus, a
  text control's caret and selection, scroll offsets, the open tab and expanded
  panes now survive a patch. The browser gets this from its morphing library;
  the desktop rebuilds and swaps, so typing in a field while a stream patched
  the page above it used to cost the cursor mid-word.
- **`display` works on JavaFX.** The state has been on `UiNode` since v0.1.3,
  folded into a style class that this renderer never read — a `HIDDEN` node
  stayed on screen. `HIDDEN` now takes the node out of the layout and `BLANK`
  leaves its space behind, matching `display:none` and `visibility:hidden`.
- **Table cell templates are applied on JavaFX.** A column can paint its cells
  as nodes rather than text, with `{dataKey}` placeholders filled per row.
  Without it a column meant to be a link showed the raw value and there was no
  way in.
- **A second dialog under the same id came up empty on JavaFX.** A server
  swaps one dialog for another by removing it and appending the replacement,
  both in one patch. The operations were being reordered — the dialog ones
  applied inline, the rest collected and run afterwards — so the remove landed
  after the append had already claimed the id, and deleted the content it had
  just built. Patch operations run in sequence now, because a patch means what
  it means in order.
- **SVG line art is drawn on JavaFX.** A brand logo written as SVG used to be
  skipped: JavaFX has no SVG support, and the libraries that add it bring a
  rendering engine. But the icon sprite was already being rebuilt as shapes,
  and a logo is very often the same kind of drawing — so that machinery now
  handles any document of the sort, groups and viewBoxes and stroke widths
  included. A logo in `currentColor` takes the brand's own colour, so it lights
  up on the dark band without a second asset. Gradients, text and masks are
  still out of reach and come back as nothing rather than as something wrong.
- **A JavaFX dialog scrolls instead of growing off the screen.** A window sizes
  itself to its content, and a long form grew past the bottom with the Close
  button somewhere below the taskbar. The body scrolls now and the window stops
  at four fifths of the screen's visual bounds.
- **A field's trailing action is drawn on JavaFX.** A path field's "Browse…"
  button was simply absent, leaving the path to be typed from memory.
- **Paging worked off by one on JavaFX.** `page` is one-based, as the SPA has
  always read it, and both the list and the table pager assumed zero. On a
  16-item list of pages of 10 the first page was labelled "2 / 2", Previous was
  enabled there, and pressing it asked the server for page 0.
- **The JavaFX header is the dark band the web draws.** It was painted in the
  surface colour with dark text — the same header in name only. The
  `--sui-header-*` tokens now exist on the desktop too, so brand, navigation
  and the user widget read against the band, and a host can relight it the same
  way. An SVG brand logo is skipped with a note rather than silently never
  appearing: JavaFX draws raster formats only.

## [0.1.3] - 2026-08-17

### Added

- The entire Lucide set ships in the icon sprite.
- `display` state (`hidden` / `blank`) on every `UiNode`, folded into the css
  class so every renderer inherits it without per-template handling.
- `ai` and `bot` icon tokens; `ai` is now a brain, and `tools` a wrench.

### Fixed

- The sprite build no longer fuses attribute names, which had been producing a
  sprite that rendered nothing.

## [0.1.2] - 2026-08-17

### Added

- `UiIFrame` — an embedded browsing context.

## [0.1.1] - 2026-08-17

### Added

- `UiScrollPane` — a scrolling viewport that can stick to the newest content.
- `PASSWORD` field type, with an eye toggle.
- Leading header icon on lists and tables.
- `cssClass` and a wide variant on dialogs.
- Enter submits a form's primary action.

### Changed

- Tabbed sections enclose their panel, so the bar and the panel read as one
  card.

### Fixed

- The icon inset survives on compact header-extra inputs.
- Assorted mobile header fixes.

## [0.1.0] - 2026-07-21

First public release: the `UiNode` vocabulary, the dual renderer (SSR
Handlebars + SPA TypeScript), the visual editor, and the JSON, markdown,
diagram and chart extensions.
