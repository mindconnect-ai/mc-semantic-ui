---
title: Endpoints
sidebar_position: 10
---

# Endpoints

An endpoint is the server side of a [trigger](./triggers.md): a button calls an
address, the server answers with a `UiPage` or a `UiPatch`. The endpoint modules
let you write that server side **once, without a web framework**, and mount it
on whatever serves it.

There are four modules:

| Module | Package | What it holds |
|---|---|---|
| `mc-semantic-ui-endpoint` | `ai.mindconnect.ui.endpoint` | The neutral part: `UiRoute`, `UiEndpoints`, `UiRouter`, `UiHandler`, `UiFilter`, `UiRequest`, `UiResponse`, `UiSession`, `UiEventSink`, `UiUploadedFile`, `UiContent`. No Spring, no servlet API. |
| `mc-semantic-ui-endpoint-spring` | `ai.mindconnect.ui.endpoint.spring` | The adapter for Spring MVC. Mounts every route as one `RouterFunction`. |
| `mc-semantic-ui-endpoint-jdk` | `ai.mindconnect.ui.endpoint.jdk` | The adapter for the HTTP server that ships with the JDK. For tests, demos and small tools. |
| `mc-semantic-ui-endpoint-quarkus` | `ai.mindconnect.ui.endpoint.quarkus` | The adapter for Quarkus. Mounts every route on the Vert.x Web router Quarkus answers HTTP with. |

An endpoint takes a `UiRequest` and returns a `UiResponse`. Neither knows about
HTTP: there are no status codes, no header names, no `MultipartFile`. The
adapter translates in both directions. The same endpoints can therefore be
called from a test or a desktop client with no server in between.

## When to use it

- Use it for **UI endpoints**: the calls behind buttons, forms, links, uploads
  and streams of a Semantic UI screen.
- A **public REST API** stays with the host framework. Endpoints answer with
  pages and patches, not with resources, and there is no OpenAPI description.
- **Existing annotated Spring controllers keep working.** The Spring adapter
  mounts its routes beside them, so you can move one screen at a time or not
  at all.

The page uses one example throughout: a small screen that lists, creates,
deletes, exports, imports and runs *agents*. `AgentService` and `AgentPages`
(which builds the `UiPage` trees) are the application's own classes and are not
shown.

:::tip
The lines on this page can be generated: annotate a plain class and the
annotation processor writes the route constants, typed trigger methods and
`handle(...)` calls. See [Endpoints with annotations](./endpoint-annotations.md).
This page describes what lies underneath, which is also what the generated code
uses.
:::

## Writing endpoints

A group of endpoints that belong together implements `UiEndpoints`. It declares
its routes as constants and says in `register(UiRouter)` which handler answers
which route.

```java
public final class AgentEndpoints implements UiEndpoints {

    public static final UiRoute LIST   = UiRoute.get("/agents");
    public static final UiRoute NEW    = UiRoute.get("/agents/new");
    public static final UiRoute DETAIL = UiRoute.get("/agents/{name}");
    public static final UiRoute SAVE   = UiRoute.post("/agents");
    public static final UiRoute DELETE = UiRoute.delete("/agents/{name}");
    public static final UiRoute EXPORT = UiRoute.get("/agents/export").download();
    public static final UiRoute IMPORT = UiRoute.post("/agents/import").upload();
    public static final UiRoute RUN    = UiRoute.post("/agents/{name}/run").streaming();

    private final AgentService agents;
    private final AgentPages pages;
    private final AgentRuns runs;

    public AgentEndpoints(AgentService agents, AgentPages pages, AgentRuns runs) {
        this.agents = agents;
        this.pages = pages;
        this.runs = runs;
    }

    @Override
    public void register(UiRouter router) {
        router.handle(LIST,   r -> UiResponse.page(pages.list(agents.search(r.query("q", "")))));
        router.handle(NEW,    r -> UiResponse.page(pages.create()));
        router.handle(DETAIL, r -> UiResponse.page(agents.find(r.path("name")).map(pages::detail)));
        router.handle(SAVE,   this::save);
        router.handle(DELETE, this::delete);
        router.handle(EXPORT, this::export);
        router.handle(IMPORT, this::importAgents);
        router.handle(RUN,    this::run);
    }

    // handlers follow below
}
```

A route is a verb and a path template. `{name}` marks a value in the path.
`UiRoute.get`, `post`, `put` and `delete` create one. `download()`, `upload()`
and `streaming()` return a copy that tells the *client* what to do with the
answer; they only change the trigger built from the route (see
[Building triggers from routes](#building-triggers-from-routes)). The handler
still has to return the matching kind of response.

A verb and path can be handled once only. A second `handle` for the same pair
throws `IllegalStateException`. When two routes match the same address, the one
with fewer values in its path wins, so `/agents/new` and `/agents/export` are
found before `/agents/{name}`, in whatever order they were registered.

A trailing slash makes no difference. `UiRoute.get("/agents/")` is the route
`/agents` (only `/` itself keeps its slash), so handling both is handling one
route twice, and a call to `/agents/` reaches the handler of `/agents` — in the
router, on Spring and on the JDK server alike.

A handler is a `UiHandler`: one method, `UiResponse handle(UiRequest request)
throws Exception`. A lambda or a method reference will do.

### Reading the request

```java
private UiResponse save(UiRequest request) {
    AgentForm form = request.body(AgentForm.class);
    if (form.name() == null || form.name().isBlank()) {
        // Re-render only the form, with the error and what the user typed.
        return UiResponse.patch(UiPatch.of().patch(
                UiPatch.Operation.replace("agent-form", pages.form(form, "Please enter a name."))));
    }
    agents.save(form.name(), form.retries());
    return UiResponse.navigate(DETAIL.url(form.name()));
}

public record AgentForm(String name, int retries) {}
```

`body(Class)` reads what was sent into a class or record. It works the same
whether the client posted JSON (the SPA) or an HTML form (a page without
JavaScript), so one handler serves both. Unknown properties are ignored. It
returns `null` when nothing was sent. A body that does not fit the type is the
caller's mistake: the router answers it with `UiResponse.invalid(...)`, a `400`
over HTTP, unless an `onError` mapping says otherwise.

Everything a handler can read:

| Call | What it returns |
|---|---|
| `path("name")` | A value from the path, by the name it has in the template. |
| `path("id", UUID.class)`, `query("page", int.class)` | The value as a number, boolean, `UUID` or enum. One that does not read as that is answered as invalid. An absent query value is `null`, or `0` / `false` for a primitive. |
| `query("q")` | A value from the query string, or `null`. |
| `query("q", "")` | The same with a fallback. |
| `query("page", 1)` | A whole number; the fallback when absent or not a number. |
| `query("size", int.class, "20")` | The typed value, read from the fallback text when it is absent or empty. |
| `requireQuery("path", String.class)` | For an endpoint that cannot do without the value: absent or empty is answered as invalid. |
| `queries("tag")` | Every value under that name; empty when none. |
| `body(AgentForm.class)` | The JSON body or the form fields, read into the type. |
| `form()` | The same data as flat name/value pairs (`Map<String, String>`); empty when nothing was sent. Of a form field sent several times it has the first value. |
| `fields("tags")` | Every value a posted form has under that name, for a group of checkboxes or a multi-select. `body(Class)` reads such a field into a `List`, also when only one was ticked. |
| `requireBody(AgentForm.class)` | Like `body`, for an endpoint that cannot do without one: nothing sent is answered as invalid instead of handing the handler a `null`. |
| `uploads()` | The uploaded files as `List<UiUploadedFile>`; empty when none. |
| `uploads("attachment")` | Only the files that came in that form field. |
| `requireUploads("attachment")` | The same, for an endpoint that cannot do without a file: none is answered as invalid. |
| `header("If-None-Match")` | A header of the call, by a name in any case, or `null`: when it was not sent, or the transport has none. |
| `cookie("relogin")` | A cookie the caller sent, by its exact name, or `null`. Read from the `Cookie` header, so a transport without headers has none. |
| `host()` | The name of the host the caller addressed, without a port, as the caller sees it: behind a proxy the outside name, where the transport trusts the proxy's forwarded headers. `null` when the transport does not know. |
| `prefersHtml()` | Whether the caller would rather have a page as HTML than as JSON: of the two, the one `Accept` weighs higher, of equal weights the first. A browser loading the address, as opposed to the SPA fetching it. |
| `user()` | Who is signed in, as a `java.security.Principal`, or `null`. |
| `value("tenant", String.class)` | A named value the host put in for this call, or `null`. |
| `locale()` | The user's locale. |
| `session()` | State that lives as long as the user's session. |
| `route()` | The route that was called. |

A header or a cookie only for an endpoint that asks for one by name: a
conditional request's `If-None-Match`, say. What the host knows and the
logic needs comes in through `user()` and `value(...)`; the host fills them (see
[`UiRequestCustomizer`](#running-on-spring-boot) for Spring and
[`customize`](#running-on-the-jdk-server) for the JDK server). Signing in is
the host's business. `user()` only says who it was.

`host()` is not `header("Host")`: behind a proxy the `Host` header names the
server the proxy talks to, and the name the browser used comes in a forwarded
header, which may only be believed where a proxy is known to set it. That is
the transport's to decide. On Spring it is the servlet's server name, so it
follows `server.forward-headers-strategy` (`native` or `framework`); without
it, it is the `Host` header. The JDK server reads the `Host` header and trusts
no forwarded header. Use it for what differs by address, such as one
installation serving several brands.

`session()` keeps one object per key and creates it the first time it is asked
for:

```java
private UiResponse delete(UiRequest request) {
    String name = request.path("name");
    agents.delete(name);

    List<String> deleted = request.session().get("deleted-agents", ArrayList::new);
    deleted.add(name);

    return UiResponse.page(pages.list(agents.search(""))
            .toast(UiToast.info(deleted.size() + " deleted in this session.")));
}
```

To keep a value in place of the one before, such as the chat the user last
looked at, `put(key, value)` replaces it, and `remove(key)` or a `null` value
takes it out:

```java
request.session().put("last-shown-chat", chatId);
```

`get(key)` reads a value without creating anything — not the value, not the
session — and gives `null` when there is none:

```java
String chatId = request.session().get("last-shown-chat");
```

An upload arrives as `UiUploadedFile` records: `field()`, `name()`,
`contentType()`, `size()` and `content()`. `content().open()` opens the bytes
and the caller closes the stream. The file name is what the client claimed;
never use it as a path.

```java
private UiResponse importAgents(UiRequest request) throws Exception {
    int count = 0;
    for (UiUploadedFile file : request.uploads()) {
        try (var in = file.content().open()) {
            count += agents.importCsv(in);
        }
    }
    return UiResponse.page(pages.list(agents.search(""))
            .toast(UiToast.success(count + " agents imported.")));
}
```

Ordinary fields sent along with the files — the values of an upload trigger's
payload node, `IMPORT.triggerFrom("import-options")` — are in `form()`, and
`body(type)` reads them into a record the way it reads a posted form:

```java
record ImportOptions(boolean replace, String note) { }

ImportOptions options = request.body(ImportOptions.class);   // replace=true, note=…
```

With [annotations](./endpoint-annotations.md) that is a second parameter beside
the file: `UiPatch importCsv(UiUploadedFile file, ImportOptions options)`.

An upload above the host's limit is not read. The adapter still calls the
route, with a request whose body, form and uploads are missing; reading any of
them throws `UiRequest.TooLargeException`, which the router answers with
`UiResponse.tooLarge(...)`, a `413`. Map it to what the user should see instead:

```java
router.onError(UiRequest.TooLargeException.class, e -> UiResponse.patch(UiPatch.of()
        .toast(UiToast.error("Files may be 10 MB at most.").title("Upload failed"))));
```

On Spring the limit is `spring.servlet.multipart.max-file-size` and
`max-request-size`. Spring reads the parts before it chooses a route, so the
adapter also brings a `HandlerExceptionResolver`
(`UiEndpointRouterFunction.uploadLimit`, declared by the auto-configuration)
that sends a refused upload to the route of the router it was meant for; an
upload to any other address goes on to Spring's own handling. With
`spring.servlet.multipart.resolve-lazily=true` the route reads the parts itself
and the resolver is not needed; with multipart switched off in Spring
(`spring.servlet.multipart.enabled=false`) the route reads the servlet
container's parts, and the container's own limit (a `MultipartConfigElement`)
counts. The handler sees the same request in all three cases: the path and
query values, the headers and the caller, and a body that is too large. A
servlet without any multipart configuration cannot read parts at all; that is a
setup mistake, not an upload that is too large. The JDK server takes `maxBodySize(bytes)`, for
every body; without it there is no limit.

### Answering

`UiResponse` names the outcome, not how it travels. Each adapter translates.

| Factory | Meaning | Over HTTP |
|---|---|---|
| `UiResponse.page(page)` | A whole page. | `200`. JSON or HTML, whichever the `Accept` header prefers: HTML for a browser loading the address — or the application's [shell](#one-address-per-screen-the-app-shell) where it has one —, JSON for the SPA's fetch. |
| `UiResponse.page(optional)` | The page, or not found when the `Optional` is empty. | As `page` or `notFound`. |
| `UiResponse.patch(patch)` | Changes to the page the user is looking at. | `200`, JSON. |
| `UiResponse.text(text)`, `text(text, contentType)` | Text that is not a page: markdown, CSV, a log. | `200` with that content type, `text/plain` when none is given; UTF-8. |
| `UiResponse.html(html)` | A document of the application's own rather than a page of the framework: an SPA shell, a sign-in page. | `200`, `text/html`, UTF-8. |
| `UiResponse.notFound()`, `notFound(message)`, `notFound(message, contentType)` | What was asked for does not exist; optionally what, in plain text or a document of its own. | `404`, with the message as plain text, or of the given type, if there is one. |
| `UiResponse.forbidden()`, `forbidden(message)`, `forbidden(message, contentType)` | The user may not do this; optionally why, in plain text or a document of its own. | `403`, with the message as plain text, or of the given type, if there is one. |
| `UiResponse.unauthorized()`, `unauthorized(message)`, `unauthorized(message, contentType)` | Nobody is signed in, and this needs somebody; optionally how to sign in, in plain text or a document of its own. | `401`, with the message as plain text, or of the given type, if there is one. |
| `UiResponse.invalid()`, `invalid(message)`, `invalid(message, contentType)` | What was sent cannot be used. For mistakes in the call itself; what a user typed wrong is better answered with a patch that marks the field. | `400`, with the message as plain text, or of the given type, if there is one. |
| `UiResponse.tooLarge()`, `tooLarge(message)`, `tooLarge(message, contentType)` | What was sent or asked for is more than the endpoint takes or gives. | `413`, with the message as plain text, or of the given type, if there is one. |
| `UiResponse.unavailable()`, `unavailable(message)`, `unavailable(message, contentType)` | The call was right, but something the endpoint needs is switched off or not reachable. | `503`, with the message as plain text, or of the given type, if there is one. |
| `UiResponse.failed()`, `failed(message)`, `failed(message, contentType)` | The endpoint tried and did not manage. For a failure it reports itself; one it does not expect is simply thrown. | `500`, with the message as plain text, or of the given type, if there is one. |
| `UiResponse.navigate(url)` | Continue at another address. | `303` with `Location`, so the client follows with a GET whatever the verb was. |
| `UiResponse.done()` | Done, and there is nothing to show for it: a stream cancelled, a mark removed. | `204`, no body. |
| `UiResponse.json(value)` | Data for a script rather than a screen: a list, a record, a single node, written as JSON as it is, with no page or patch around it. A `UiNode` is written as the node's JSON. | `200`, `application/json`. Spring writes it with the application's message converters. |
| `UiResponse.file(...)` | A file for the user to keep. | `200` with `Content-Disposition: attachment` (the file name as UTF-8) and `X-Content-Type-Options: nosniff`. The content type is `application/octet-stream` when none is given or the given one cannot be read. `Content-Length` only when the size is known. |
| `UiResponse.file(...).inline()` | The same file, for the browser to show in place: an image, a PDF. | As above with `Content-Disposition: inline`. |
| `UiResponse.file(name, contentType, out -> ...)` | A file that is made while it is sent: an archive, an export. | As `file`, without `Content-Length`. See below. |
| `UiResponse.stream(...)` | A stream of events that outlives the call. | `200`, `text/event-stream`, with the headers `Sui-Stream-Channel`, `Sui-Stream-Label` and `Sui-Stream-Return-Href` for the values that were given. |

Every refusal — not found, forbidden, unauthorized, invalid, too large, unavailable, failed —
says why in plain text, or in a document of its own when it names a content
type: the record carries a `contentType` beside the `message`, and each has
the same three factories — `x()`, `x(message)`, `x(message, contentType)`.
`UiResponse.forbidden(page, "text/html")` is a page of the application's own
that comes with a `403`, where a raw status would only say the number.

A file is either bytes you supply or a file on disk:

```java
private UiResponse export(UiRequest request) {
    byte[] csv = agents.exportCsv();
    return UiResponse.file("agents.csv", "text/csv", csv.length, () -> new ByteArrayInputStream(csv));
}
```

`UiResponse.file(Path, contentType)` takes name and size from the file. Pass
`-1` as the size when it is not known, and `null` as the content type for plain
bytes.

Streams have their own section: [Streaming](#streaming).

A written file is on its way with the first byte, and from then on the answer
cannot change. So decide first whether there is anything to send, and answer
with something else if not:

```java
handle(EXPORT, r -> {
    var archive = archives.find(r.path("id"));
    if (archive.isEmpty()) return UiResponse.notFound("No such archive");
    if (archive.get().size() > LIMIT) return UiResponse.tooLarge("Archive exceeds 200 MB");
    return UiResponse.file("export.zip", "application/zip", out -> archive.get().writeTo(out));
});
```

### Headers, cookies and caching

Where a caller needs a header, any answer can carry one, and any answer can say
how long it may be kept:

```java
handle(ICON, r -> UiResponse.file(icon, "image/png").inline().cacheFor(Duration.ofHours(1)));
handle(STYLE, r -> UiResponse.text(css, "text/css").cacheForEveryone(Duration.ofDays(1)));
handle(ICON_NAMES, r -> UiResponse.json(names).withHeader("Cache-Control", "max-age=86400"));
```

`cacheFor(duration)` is the meaning: the caller may keep the answer for that
long, for itself only. On the web it is `Cache-Control: private, max-age=…`.
`cacheForEveryone(duration)` lets a cache shared by many callers keep it too,
`Cache-Control: public, max-age=…`: only for what is the same whoever asks.
`cacheFor(Duration.ZERO)` means: do not keep it. Both put a
`UiResponse.Caching(duration, forEveryone)` into the answer's `WithHeaders`.

A cookie is set the same way, and read back with `cookie(name)` or `@UiCookie`:

```java
return UiResponse.forbidden(page, "text/html")
        .withCookie(UiResponse.Cookie.of("relogin", "1").withMaxAge(Duration.ofMinutes(10)));
```

`Cookie.of(name, value)` is hidden from scripts, `SameSite=Lax`, for the whole
application (the context path on Spring, `/` on the JDK server) and kept until
the browser closes; `withMaxAge`, `withPath`, `withSameSite`, `withHttpOnly`
and `withSecure` change that, and a zero `maxAge` removes the cookie. Spring
marks it `Secure` by itself when the call came over HTTPS. A later cookie of
the same name replaces an earlier one; `withCookie(name, value, maxAge)` is the
short form.
`withHeader(name, value)` adds a header as it is; a later one of the same name,
in any case, replaces an earlier one, an explicit `Cache-Control` wins over
`cacheFor`, and a header given here wins over the one the adapter sets for the
kind of answer (a `Content-Type`, say). A transport without headers ignores
them.

They wrap the answer in a `UiResponse.WithHeaders`, which only whoever calls
`router.dispatch` sees — the adapters, a test. A filter never does: the router
hands it the answer without the headers and puts them back around whatever the
filter returns, so a filter that puts every `Page` into a layout finds a page
with an `ETag` too, and the `ETag` stays. Headers the filter adds itself win.

## Building triggers from routes

The route constants are public so that the components that draw the screen can
build their triggers from them. The address a button calls and the address the
router answers are then the same object and cannot drift apart.

```java
// A route with a path value: values are given in the order they appear.
UiAction.danger("delete", "Delete")
        .confirm("Delete " + agent.name() + "?")
        .onClick(AgentEndpoints.DELETE.trigger(agent.name()));

// Send the values of a node along, typically a form.
UiForm.of("agent-form", "New agent")
        .field(UiField.text("name", "Name", "").asEditable().asRequired())
        .field(UiField.number("retries", "Retries", 3).asEditable())
        .action(UiAction.primary("save", "Save")
                .onClick(AgentEndpoints.SAVE.triggerFrom("agent-form")));

// Add query values.
UiAction.secondary("search", "Search")
        .onClick(AgentEndpoints.LIST.to().query("q", "billing").trigger());
```

| Call | Result |
|---|---|
| `ROUTE.trigger(pathValues...)` | A `UiTrigger` that calls the route. |
| `ROUTE.triggerFrom(payloadNodeId, pathValues...)` | The same, sending the values of the node `payloadNodeId` along. |
| `ROUTE.to(pathValues...)` | A `UiRoute.Target` to add to: `.query(name, value)`, `.payload(nodeId)`, then `.trigger()` or `.url()`. |
| `ROUTE.url(pathValues...)` | Only the address, for `UiTrigger.go(...)`, a link or `UiResponse.navigate(...)`. |

Path and query values are URL-encoded for you. A `null` query value adds
nothing. The number of path values must match the template; otherwise the call
throws `IllegalArgumentException` when the page is built, not when the button is
clicked.

The trigger takes its behaviour from the route. A route declared with
`download()` builds a `DOWNLOAD` trigger, `upload()` an `UPLOAD` trigger,
`streaming()` a `STREAM` trigger; all others apply the response.

```java
UiAction.secondary("export", "Export").onClick(AgentEndpoints.EXPORT.trigger());

UiUpload.of("import", "Import agents")
        .name("files")
        .onUpload(AgentEndpoints.IMPORT.trigger());

UiAction.primary("run", "Run").onClick(AgentEndpoints.RUN.trigger(agent.name()));
```

### Row actions: `UiRoute.ROW_ID`

A table's row action is one template that the client copies into every row,
replacing `{id}` in the url with the row's id. Pass `UiRoute.ROW_ID` where the
row supplies the value, and the url keeps that placeholder:

```java
UiTable.of("agents", "Agents")
        .column(UiColumn.text("name", "Name"))
        .row(Map.of("id", "billing", "name", "billing"))
        .rowAction(UiAction.danger("delete", "Delete")
                .onClick(AgentEndpoints.DELETE.trigger(UiRoute.ROW_ID)));   // DELETE /agents/{id}
```

`ROW_ID` works as a query value as well.

## Running on Spring Boot

Add the adapter. It brings the neutral module with it.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-endpoint-spring</artifactId>
  <version>0.6.0</version>
</dependency>
```

Then declare the endpoints as a bean. That is all the wiring there is.

```java
@Component
public final class AgentEndpoints implements UiEndpoints {
    // as above; Spring injects AgentService, AgentPages and AgentRuns
}
```

`UiEndpointAutoConfiguration` collects every `UiEndpoints` bean into one
`UiRouter` and mounts it on Spring MVC as a `RouterFunction`. The routes are
served beside your `@Controller` classes, behind the same security filters and
interceptors. It applies to servlet applications (Spring MVC), not to WebFlux.

What the adapter puts into the request:

- `user()` is the servlet request's user principal, so whatever Spring Security
  (or any other filter) established.
- `locale()` is the request's locale.
- `session()` is backed by the `HttpSession`. The session is only created when
  a handler first asks for a value.
- Uploads come from Spring's multipart handling; the usual
  `spring.servlet.multipart.*` limits apply.

### HTML needs the SSR setup

A page is answered as JSON or as HTML depending on `Accept`. The HTML is
rendered by the same converter that serves annotated controllers, so it needs
the [SSR setup](./server-side-rendering.md#enable-it) that already exists:

```yaml
mindconnect:
  sui:
    ssr:
      enabled: true
```

and Handlebars on the classpath, which is optional in the core:

```xml
<dependency>
  <groupId>com.github.jknack</groupId>
  <artifactId>handlebars</artifactId>
  <version>4.3.1</version>
</dependency>
```

Without it a browser that asks for HTML gets a `406`. A JSON-only backend for
the SPA client needs neither, and an application with an SPA shell of its own
declares that instead (next section).

### One address per screen: the app shell

An application whose browser side is a single-page app has a shell: an HTML
document that loads the scripts and then fetches each screen as JSON. With a
`UiAppShell` bean, a browser that loads the address of a page gets the shell,
and the SPA's fetch of the same address gets the page. So a screen has one
address, the one in the address bar, and there is no second address for the
data, no forward and no servlet filter:

```java
@Bean
UiAppShell shell(Shells shells) {
    return (request, page) -> UiResponse.html(shells.indexFor(request.host())).cacheFor(Duration.ZERO);
}
```

The router answers with the shell when a `GET` has been answered with a page
and the caller `prefersHtml()`; it answers in the page's place, without the
page's headers and cookies. Everything else a route answers goes out as it is:
a file, JSON, a stream, a refusal, a page fetched as JSON. The page is worked
out first, so an address that does not exist is a `404` for the browser too;
the shell may use the page, to seed itself with it. The router has it as
`router.shell(...)`, so the JDK server does the same, and so does a test that
calls `dispatch` with an `Accept` header. On Spring the auto-configuration also
applies the shell to the pages that annotated controllers answer
(`UiAppShellAdvice`), so a screen that is still a controller has one address
too.

### Optional beans

A `UiFilter` bean runs around every call (see
[Filters and errors](#filters-and-errors)). Several filters run in bean order,
the first outermost.

```java
@Bean
UiFilter signedInOnly() {
    return (request, next) -> request.user() == null ? UiResponse.forbidden() : next.handle(request);
}
```

A `UiEndpointFilter` bean runs around the routes of some annotated classes
only: the layout of one part of the application, a check that one module
needs. It picks the classes by package, or with a predicate of your own
(`UiEndpointFilter.of(type -> ..., filter)`):

```java
@Bean
UiEndpointFilter adminShell(AdminLayout layout) {
    return UiEndpointFilter.inPackage("com.acme.admin", layout::wrap);
}
```

It reaches the [annotated classes](./endpoint-annotations.md) the adapter binds
by itself. Routes from a `UiEndpoints` bean have no class to pick by; for
those use `UiFilter.only(...)` or add them yourself with
`router.add(endpoints, filter)`.

A `UiRequestCustomizer` bean adds what only the host knows to every request
before it is dispatched. It sees the `HttpServletRequest` and the request
builder:

```java
@Bean
UiRequestCustomizer tenant() {
    return (http, request) -> request.value("tenant", http.getHeader("X-Tenant"));
}
```

A handler reads it with `request.value("tenant", String.class)`. A `null` value
is left out. A value can also be given as a supplier, by name or by type; it is
then worked out only when a handler reads it, and once. Use that for what is
costly or may refuse, such as resolving the caller:

```java
request.value(UserId.class, () -> users.require(http));   // read with request.value(UserId.class)
```
 The customizer can also replace the user:
`request.user(richerPrincipal)`.

Request bodies are read with the application's own `ObjectMapper` bean, so
`body(Class)` sees a record the way a controller's `@RequestBody` does. (On
other hosts, pass one with `builder.mapper(...)`; without, the framework uses a
default mapper that ignores unknown properties.)

At start-up the adapter logs a warning for every controller method that
answers the same verb and path as a UI endpoint. The endpoint is asked first,
so such a method is never called. That is what you want while a screen moves
over, and worth knowing otherwise.

A `UiRouterCustomizer` bean finishes the router after the endpoints and filters
are in. It is the place to map exceptions with `onError`:

```java
@Bean
UiRouterCustomizer errors() {
    return router -> router.onError(NoSuchElementException.class, e -> UiResponse.notFound());
}
```

### Your own `UiRouter` bean

To build the router entirely by yourself, declare it as a bean. The
auto-configured one then steps aside, and with it the collecting of
`UiEndpoints`, `UiFilter` and `UiRouterCustomizer` beans, so add what you need
yourself. The adapter still mounts it. Without Spring Boot, declare the mount yourself as
a bean: `UiEndpointRouterFunction.of(router)`, or
`UiEndpointRouterFunction.of(router, customizers)`.

## Running on the JDK server

`UiHttpServer` serves the same endpoints from `com.sun.net.httpserver`, the
HTTP server that ships with the JDK. There is no web framework and no
container.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-endpoint-jdk</artifactId>
  <version>0.6.0</version>
</dependency>
```

Add the Handlebars dependency from above as well if the server should answer
with HTML.

```java
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.endpoint.jdk.UiHttpServer;
import ai.mindconnect.ui.ssr.SuiHtmlDocument;
import ai.mindconnect.ui.ssr.SuiServerRenderer;

public final class AgentApp {

    public static void main(String[] args) throws Exception {
        var agents = new AgentService();
        var router = new UiRouter()
                .add(new AgentEndpoints(agents, new AgentPages(), new AgentRuns(agents)));

        var server = UiHttpServer.on(router)
                .port(8080)
                .html(new SuiHtmlDocument(new SuiServerRenderer())::render)
                .start();

        System.out.println("http://127.0.0.1:" + server.port() + AgentEndpoints.LIST.url());
    }
}
```

The builder:

| Call | Effect |
|---|---|
| `port(int)` | The port to listen on. `0`, the default, picks a free one; `server.port()` says which. |
| `host(String)` | The address to listen on. The default is `127.0.0.1`, the local machine only. |
| `html(Function<UiPage, String>)` | How a page becomes an HTML document. Without it every page is answered as JSON. |
| `assets(SuiAssetRegistry)` | Serves the [asset registry](./extension-assets.md) at `/sui/assets` and `/sui/assets.js`. |
| `sessionTimeout(Duration)` | How long a session is kept after it was last used. 30 minutes by default; zero or less keeps sessions until the server stops. |
| `customize(BiConsumer<HttpExchange, UiRequest.Builder>)` | Adds what only this host knows to every request: a user, a tenant. |
| `start()` | Starts the server and returns it. `close()` stops it. |

Besides the routes the server serves files from the classpath, from the same
folders Spring Boot uses: `META-INF/resources`, `static/` and `public/`. That
covers the Semantic UI stylesheets and scripts under `/sui/` (they are in the
core's jar) and whatever the application keeps in `src/main/resources/static/`.
Routes are asked first, so a file can never shadow an endpoint.

The session is kept in memory and found again through a `SUI_SESSION` cookie.
It is created when a handler first asks for a value and forgotten once it has
been idle for longer than `sessionTimeout`.
An exception that no `onError` maps is answered with a `500` and the
exception's text.

### HTML and SPA mode

With `html(...)` as in the `main` above, a browser gets a finished HTML page:
links and forms work without JavaScript. An HTML form can only `GET` and
`POST`, so the rendered markup sends `DELETE`, `PUT` and `PATCH` as a `POST`
with a hidden `_method` field; the server reads it and calls the route that
was meant.

To turn the page into a live SPA, serve a bootstrap script and pass its address
to `SuiHtmlDocument`. Put the script where the server finds static files, for
example `src/main/resources/static/spa/bootstrap.js`:

```js
import { SuiRenderer, installDefaultHandlers } from "/sui/renderer.js";
import { SuiEventBus } from "/sui/eventbus.js";

const root = document.getElementById("sui-root");
const renderer = installDefaultHandlers(new SuiRenderer(root));
const bus = new SuiEventBus(renderer, root);
window.suiBus = bus;
```

Then render every page with options that name it. `Options` takes the theme,
the bootstrap url and extra HTML for the `<head>`; any of them may be `null`.

```java
var document = new SuiHtmlDocument(new SuiServerRenderer());
var options = new SuiHtmlDocument.Options("dark", "/spa/bootstrap.js", null);

var server = UiHttpServer.on(router)
        .port(8080)
        .html(page -> document.render(page, options))
        .start();
```

The first request is still answered with HTML. From then on the bus fetches
JSON from the same routes and applies pages and patches in place.

If the application uses extensions (charts, kanban, ...), hand the server the
asset registry too. It then serves the list of assets, and the registry's
stylesheets go into the head:

```java
var assets = SuiAssetRegistry.fromClasspath();
var options = new SuiHtmlDocument.Options(null, "/spa/bootstrap.js", assets.headTags());

var server = UiHttpServer.on(router)
        .assets(assets)
        .html(page -> document.render(page, options))
        .start();
```

and the bootstrap script installs them before anything is re-rendered:

```js
import { installAll } from "/sui/assets.js";

await installAll(renderer, bus);
```

### What it is for

:::warning Not for the open internet
`UiHttpServer` is for **tests, demos and small tools**. It has **no login** and
**no CSRF check**, and it keeps **uploads in memory**: a request body is read
completely before the handler runs. Sessions are held in memory. It listens on `127.0.0.1` unless told otherwise. Keep it that way, or
put the application on Spring.
:::

## Running on Quarkus

`mc-semantic-ui-endpoint-quarkus` serves the same endpoints from a Quarkus
application. It mounts them on the Vert.x Web router Quarkus answers HTTP
with, so they sit beside the application's own REST resources and routes.

```xml
<dependency>
  <groupId>ai.mindconnect</groupId>
  <artifactId>mc-semantic-ui-endpoint-quarkus</artifactId>
  <version>0.6.1</version>
</dependency>
```

Having the jar on the classpath is enough: its `UiEndpointRoutes` bean mounts
the routes when Quarkus sets up its router. It takes the application's
`UiRouter` bean when there is one. Otherwise it makes a router from the beans
it finds:

| Bean | Effect |
|---|---|
| a class annotated `@UiEndpoint` | Its routes, through the binding the annotation processor wrote. Quarkus removes a bean nothing injects, so annotate the class `@Unremovable` as well. |
| `UiEndpoints` | Its routes. |
| `UiFilter` | Runs around every call. |
| `UiAppShell` | The document a browser gets for every screen, as on [Spring](#one-address-per-screen-the-app-shell). |
| `UiRequestCustomizer` | Adds what only this host knows to every request: a user, a tenant. It gets the Vert.x `RoutingContext`. |
| `UiCallInterceptor` | Runs around the answering of a call, on the thread that answers it. The place to bind what the application keeps per thread. |
| `ObjectMapper` | Reads bodies and writes answers. Without one the adapter uses its own. |
| `SuiAssetRegistry` | Served at `/sui/assets` and `/sui/assets.js`. Without one it is the registry of the classpath. |

```java
@ApplicationScoped
public class AgentUi {

    @Produces
    @Singleton
    UiEndpoints agents(AgentService agents) {
        return new AgentEndpoints(agents, new AgentPages(), new AgentRuns(agents));
    }

    @Produces
    @Singleton
    UiRequestCustomizer user(CurrentUser user) {
        return (http, request) -> request.user(user.of(http));
    }
}
```

`UiVertxMount` is what does the mounting, and an application can call it
itself, for a second router or for settings the beans do not cover:

```java
void mount(@Observes Router http) {
    UiVertxMount.of(router)
            .html(new SuiHtmlDocument(new SuiServerRenderer())::render)
            .maxBodySize(50 * 1024 * 1024)
            .mount(http);
}
```

`UiVertxMount` needs Vert.x Web only, so the same call mounts a router on a
plain Vert.x server. Its builder takes `mapper`, `html`, `assets`,
`sessionTimeout`, `maxBodySize`, `customize` and `around`.

What to know:

- **Threads.** Handlers run on a worker thread and may block. A value an
  earlier Vert.x handler bound to its thread is not there; bind it in a
  `UiCallInterceptor`.
- **Calls without a route** are passed on. The application's other routes and
  its static files answer as before, and Quarkus serves the stylesheets and
  scripts under `/sui/` from the core's jar by itself.
- **Uploads** are written to a temporary folder and removed when the call
  ends. `quarkus.http.limits.max-body-size` (10 MB by default) answers a bare
  `413` before any route is asked; keep it above `maxBodySize`.
- **Sessions** are kept in memory and found again through a `SUI_SESSION`
  cookie, as on the JDK server. The adapter has no login and no CSRF check;
  those are the application's.
- **Errors.** An exception that no `onError` maps is handed to Quarkus, which
  answers `500` with its own error page.
- **A missing `@Unremovable`** shows as a warning at start that names the
  class, and its routes answer `404`.

`demo/mc-sui-quarkus-demo` is a whole application in three classes: an
annotated endpoint class, the page, and a `UiAppShell` that renders the page
on the server and hands it to the SPA bootstrap.

```bash
mvn -f demo/mc-sui-quarkus-demo/pom.xml quarkus:dev     # http://localhost:9096
```

## Streaming

A handler that answers with `UiResponse.stream(...)` opens a stream of
server-sent events that outlives the call. Declare the route with
`streaming()`, so that its trigger makes the client read the answer as a
stream.

```java
private UiResponse run(UiRequest request) {
    String name = request.path("name");
    return UiResponse.stream(
            "agent-" + name,          // channelId: what the client knows the stream by
            "Running " + name,        // label: shown while the stream runs
            DETAIL.url(name),         // returnHref: the page the stream belongs to
            sink -> runs.start(name, sink));
}
```

`UiResponse.stream(open)` is the short form with no channel id, label or return
address; each of the three may also be `null`.

The last argument, `open`, is called once the stream is open, with the
`UiEventSink` to send to.

**`open` must return quickly.** It runs on the thread that answers the call.
Hand the sink to whatever produces the events and send from there, on the
application's own threads. The sink is safe to call from any thread.

```java
public final class AgentRuns {

    private final AgentService agents;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor();

    public AgentRuns(AgentService agents) {
        this.agents = agents;
    }

    /** Returns at once; the run sends from its own thread. */
    public void start(String name, UiEventSink sink) {
        var beat = clock.scheduleAtFixedRate(sink::heartbeat, 20, 20, TimeUnit.SECONDS);
        var run = workers.submit(() -> {
            try {
                agents.run(name, line -> sink.patch(
                        UiPatch.of().patch(UiPatch.Operation.append("run-log", UiText.of(line)))));
                sink.done();
            } finally {
                sink.close();
            }
        });
        sink.onClose(() -> {
            beat.cancel(false);
            run.cancel(true);
        });
    }
}
```

| `UiEventSink` | What it does |
|---|---|
| `send(event, data)` | Sends one event. A `String` goes out as it is, anything else as JSON. |
| `send(event, id, data)` | The same with the event's sequence number, so a client can resume after it. |
| `patch(uiPatch)` | Sends changes to the page. Every client applies them by itself; no handler is needed. |
| `trigger(uiTrigger)` | Asks the client to fire a trigger as if the page had — "fetch what changed". The browser and JavaFX clients fire it by themselves. |
| `done()` | Says the work is finished although the stream stays open, as a chat's does between turns. |
| `heartbeat()` | Tells the client the stream is still alive although there is nothing to say. |
| `close()` | Ends the stream. Sending after this does nothing. |
| `onClose(runnable)` | Runs the callback once the stream is over, whichever side ended it. |

`patch` and `done` are ordinary events under those two names, which the client
knows: it applies every `patch` event as a `UiPatch`, and `done` tells it that
the work is finished. The Spring adapter sends one heartbeat the moment a stream opens,
so the client has the response headers, and with them the channel id, before
the first event. Other event names go to handlers the page registered with
`bus.onStreamEvent(name, handler)`. See
[`STREAM` triggers](./triggers.md#stream--server-sent-events).

### Why `heartbeat()` matters

The browser's bus takes a stream that has been **silent for 60 seconds** to be
dead and drops it. An agent that thinks for two minutes before its next line
would lose its stream. So whatever produces the events calls `heartbeat()`
while it is quiet; every 15 to 30 seconds is plenty. Over HTTP a heartbeat is a
comment line that no handler sees.

It helps the server too. A client that went away is usually noticed only when
the next write fails, so a heartbeat is also what makes `onClose` fire for a
stream that has nothing to say. Use `onClose` to stop the work and the
heartbeat, as above.

## Filters and errors

A `UiFilter` runs around every call: before it, after it, or instead of it.

```java
var router = new UiRouter()
        .add(new AgentEndpoints(agents, pages, runs))
        .filter((request, next) -> {
            if (request.user() == null) return UiResponse.forbidden();      // instead
            UiResponse response = next.handle(request);                     // before / after
            return response instanceof UiResponse.Page p
                    ? UiResponse.page(layout.wrap(p.page()))
                    : response;
        });
```

`layout.wrap` stands for the application's own code that puts a page into the
shell with the navigation. Filters run in the order they were added, the first
outermost.

A filter added with `filter(...)` runs around **every** route of the router.
When one router serves several parts of an application, a filter often belongs
to one of them only, such as the layout of the admin screens. Give it to the
group it belongs to, or narrow it by route:

```java
var router = new UiRouter()
        .add(new AgentEndpoints(agents, pages, runs), adminLayout)   // around these routes only
        .add(new RegistryEndpoints(registry));

// or, for a filter that is added globally (every filter bean on Spring is):
UiFilter.only(route -> route.path().startsWith("/admin/"), adminLayout)
```

Group filters run inside the global ones. Because `UiResponse` is a sealed interface with one record per kind
(`Page`, `Patch`, `NotFound`, `Forbidden`, `Unauthorized`, `Invalid`, `TooLarge`, `Unavailable`, `Failed`, `Navigate`, `Done`, `Json`, `File`,
`Stream`), a filter can look at what a handler answered and replace it. Headers the handler set are not in
its way: see [Headers, cookies and caching](#headers-cookies-and-caching).

`onError` turns an exception thrown by a handler or a filter into a response:

```java
router.onError(NoSuchElementException.class, e -> UiResponse.notFound())
      .onError(IllegalStateException.class,
              e -> UiResponse.patch(UiPatch.of().toast(UiToast.error(e.getMessage()))));
```

The closest type wins: a mapping for `NoSuchElementException` is preferred over
one for `RuntimeException`. An exception that nobody maps is thrown on to the
caller, with one exception: a request that could not be read is answered with
`UiResponse.invalid(...)`. On Spring it then takes the usual route through Spring's error
handling; the JDK server answers `500`.

Set the router up first, then use it. Registering routes, filters or mappings
is not meant to happen while calls are being dispatched.

:::caution A filter does not cover a stream's later events
A filter that binds something for the duration of the call (a scope, a
thread-local, a transaction, a tenant context) covers the **handler only**. A
stream's events are sent later, from the application's own threads, when the
filter has long returned. Whatever the producer needs, it must take with it
when the stream is opened: read the user and the tenant in the handler and pass
them to the code that sends.
:::

## Testing without HTTP

`UiRouter.dispatch` takes a request and returns a response with no HTTP in
between. Build the request from the same route constant:

```java
class AgentEndpointsTest {

    private final AgentService agents = new AgentService();
    private final UiRouter router = new UiRouter()
            .add(new AgentEndpoints(agents, new AgentPages(), new AgentRuns(agents)));

    @Test
    void savesAnAgentAndGoesToItsPage() throws Exception {
        var response = router.dispatch(UiRequest.of(AgentEndpoints.SAVE)
                .json("{\"name\":\"billing\",\"retries\":3}")
                .user(() -> "ada")
                .build());

        var navigate = assertInstanceOf(UiResponse.Navigate.class, response);
        assertEquals("/agents/billing", navigate.url());
    }

    @Test
    void anUnknownAgentIsNotFound() throws Exception {
        var response = router.dispatch(UiRequest.of(AgentEndpoints.DETAIL)
                .path("name", "nobody")
                .build());

        assertInstanceOf(UiResponse.NotFound.class, response);
    }
}
```

The builder has one method for each thing a handler can read:
`path(name, value)`, `query(name, values...)`, `header(name, values...)`, `cookie(name, value)`,
`host(name)`, `json(text)`, `form(map)`,
`uploads(list)`, `user(principal)`, `value(name, value)`, `locale(locale)` and
`session(session)`. Filters and `onError` mappings run as they do in
production, because they belong to the router and not to the adapter.

Each request gets a fresh in-memory session unless one is given. To test state
across calls, create one with `UiSession.inMemory()` and pass it to every
request.

When a test should go through real HTTP, start the JDK server on a free port:

```java
try (var server = UiHttpServer.on(router).start()) {
    var uri = URI.create("http://127.0.0.1:" + server.port() + AgentEndpoints.LIST.url());
    // call it with java.net.http.HttpClient
}
```

## What is deliberately not in it

- **Login, OIDC, CSRF.** Signing in and protecting requests is the host's
  business. On Spring that is Spring Security, in front of the routes as it is
  in front of controllers. An endpoint only sees the result, `user()`.
- **WebSockets.** Streams are server-sent events, one direction.
- **OpenAPI.** These are UI endpoints. A public API with a description stays
  with the host framework.
- **Annotation-based parameter binding.** No `@PathVariable`, no
  `@RequestParam`. A handler reads what it needs from `UiRequest`.
- **Status codes.** A handler names the outcome and the adapter translates.
  Headers and cookies are an explicit extra in both directions, `header(name)`,
  `cookie(name)`, `withHeader(name, value)` and `withCookie(...)`; what every
  call needs from a header, such as who is calling, the host puts into the
  request as a named value.

When an endpoint needs one of these, write it as a controller of the host
framework. The two live side by side.

## See also

- **[Triggers & actions](./triggers.md)**: what the client does with the
  triggers built from routes.
- **[Server-side rendering](./server-side-rendering.md)**: how a page becomes
  HTML, and the hybrid markup that makes SPA mode possible.
- **[Endpoints with annotations](./endpoint-annotations.md)**: the same
  endpoints declared with `@UiEndpoint`, with typed trigger methods generated
  at compile time.
- **[File explorer demo](./file-explorer-demo.md)**: a complete application
  whose endpoints run on this framework (`FileExplorerEndpoints`), mounted on
  Spring Boot.
