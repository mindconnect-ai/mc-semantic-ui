---
title: Endpoints with annotations
sidebar_position: 11
---

# Endpoints with annotations

[Endpoints](./endpoints.md) are declared by hand: a route constant, a
`router.handle(...)` call, and a line that reads each value from the request.
The annotation processor writes those lines for you. You annotate a plain
class; at compile time two classes are written for it:

- `AgentRoutes`: every route as a constant, and a **typed method per route**
  that builds the trigger for a button.
- `AgentBinding`: the `router.handle(...)` calls.

Nothing is looked up by reflection at run time. What is generated is ordinary
Java you can open and read, and hand-written `UiEndpoints` keep working beside
it.

```java
@UiEndpoint("/agents")
public class AgentEndpoints {

    private final AgentPages pages;

    public AgentEndpoints(AgentPages pages) {
        this.pages = pages;
    }

    @UiGet
    UiPage list(@UiQuery String q, @UiQuery int page) {
        return pages.list(q, page);
    }

    @UiGet("/{name}")
    Optional<UiPage> detail(String name) {
        return pages.detail(name);
    }

    @UiPost
    UiPatch save(AgentForm form) {
        return pages.save(form);
    }

    @UiDelete("/{name}")
    UiPatch delete(String name) {
        return pages.delete(name);
    }
}
```

From this the processor writes `AgentRoutes` and `AgentBinding` into the same
package. The names come from the class: `Endpoints` is replaced; a class not
ending in `Endpoints` gets `Routes` and `Binding` appended. To choose the name
yourself, say `@UiEndpoint(value = "/agents", name = "Agent")` on a class
called `AgentUiService`: it gets `AgentRoutes` and `AgentBinding`.

### Routes in a package of their own

`AgentRoutes` holds only addresses and triggers. It does not refer to the
annotated class. In a layered application, where components build buttons and
the endpoints call the services that use those components, that matters: the
components can depend on the routes without depending on the endpoints. Put the
routes where the components may reach them:

```java
@UiEndpoint(value = "/agents", routes = "com.example.ui.route")
public class AgentEndpoints { ... }
```

`AgentRoutes` is then written to `com.example.ui.route`; `AgentBinding` stays
next to the endpoints. Trigger methods take the types of the path and query
values, so keep those to `String`, numbers and `UUID`, or to enums the routes'
package may see.

## Adding the processor to a Maven build

Two things are needed: the endpoint module as a normal dependency (it holds the
annotations), and the processor on the compiler's **processor path**. The
processor is used at compile time only and has no dependencies; it does not end
up in your application.

```xml
<dependencies>
  <!-- the annotations and the framework; or mc-semantic-ui-endpoint-spring / -jdk, which bring it -->
  <dependency>
    <groupId>ai.mindconnect</groupId>
    <artifactId>mc-semantic-ui-endpoint</artifactId>
    <version>0.5.0</version>
  </dependency>
</dependencies>

<build>
  <plugins>
    <plugin>
      <groupId>org.apache.maven.plugins</groupId>
      <artifactId>maven-compiler-plugin</artifactId>
      <configuration>
        <annotationProcessorPaths>
          <path>
            <groupId>ai.mindconnect</groupId>
            <artifactId>mc-semantic-ui-endpoint-processor</artifactId>
            <version>0.5.0</version>
          </path>
        </annotationProcessorPaths>
      </configuration>
    </plugin>
  </plugins>
</build>
```

Three things to watch for:

- **Other processors.** Once `annotationProcessorPaths` is set, the compiler
  runs only what is listed there. If you use Lombok, MapStruct or another
  processor, list them in the same block:

  ```xml
  <annotationProcessorPaths>
    <path>
      <groupId>org.projectlombok</groupId>
      <artifactId>lombok</artifactId>
      <version>${lombok.version}</version>
    </path>
    <path>
      <groupId>ai.mindconnect</groupId>
      <artifactId>mc-semantic-ui-endpoint-processor</artifactId>
      <version>0.5.0</version>
    </path>
  </annotationProcessorPaths>
  ```

- **A parent pom that already lists processors.** A child's list replaces the
  parent's. Write `<annotationProcessorPaths combine.children="append">` in the
  child to add to it instead.

- **Parameter names.** The processor reads them from the source, so the
  `-parameters` compiler flag is not needed for it.

The generated classes land in `target/generated-sources/annotations`. IntelliJ
IDEA takes the processor path over from the pom; after the first build the
generated class is known to the editor. Until that first build, a reference to
`AgentRoutes` shows as unresolved.

## How parameters are filled

Most parameters need no annotation. The processor decides by name and type, in
this order:

| Parameter | Where the value comes from |
|---|---|
| annotated `@UiQuery` | The query string. The name is the parameter's, or `@UiQuery("other")`. `String`, `int`, `long`, `boolean` (and their wrapper types), `UUID` or an enum. Absent: `null`, or `0` / `false` for a primitive, unless it is required or has a fallback, see [What a call must bring](#what-a-call-must-bring). |
| annotated `@UiPath("id")` | The path value `{id}`, for a parameter that is named differently: `@UiPath("id") UUID agentId`. |
| annotated `@UiUploaded("field")` | The uploaded files of one form field, as `UiUploadedFile` or `List<UiUploadedFile>`. |
| annotated `@UiBody` | The body, as below. Needed only to say that it may be missing. |
| annotated `@UiRequestHeader("If-None-Match")` | A header of the call, as `String` (absent: `null`) or `Optional<String>` (absent: empty). The name's case does not matter. A transport without headers gives nothing. |
| annotated `@UiValue` | A value the host put in for the call, such as the caller or a tenant. `@UiValue("tenant") String tenant` reads it by name; a bare `@UiValue UserId caller` finds it by the parameter's type. See [Host values](#host-values). |
| `UiRequest`, `UiSession`, `Principal`, `Locale` | By type: the request itself, its session, the signed-in user, the locale. |
| `UiUploadedFile`, `List<UiUploadedFile>` | Every uploaded file, whatever its form field (the single one is the first, or `null`). The route becomes an upload route. |
| `Map<String, String>` | The submitted fields as flat pairs: `request.form()`. |
| named like a `{value}` in the path | That path value. `String`, `int`, `long`, `UUID` or an enum. |
| anything else, **one at most** | The body: `request.requireBody(Type.class)`. A class or record, or `Map<String, Object>` for whatever the JSON holds (lists stay lists). A call that sends nothing is answered as invalid. |

A path or query value that does not read as its type (`/agents/seven` for an
`int`) is the caller's mistake and is answered with `UiResponse.invalid(...)`,
a `400` over HTTP.

### What a call must bring

A method should not have to check its parameters for `null`. What it cannot do
without, the framework checks before the method runs, and answers a call that
lacks it with `UiResponse.invalid(...)`, a `400` over HTTP:

```java
@UiPost
UiPatch save(AgentForm form) { ... }                             // no body: 400

@UiPost("/search")
UiPatch search(@UiBody(required = false) Filter filter) { ... }  // no body: filter is null

@UiGet("/file")
UiResponse file(@UiQuery(required = true) String path,           // absent or empty: 400
                @UiQuery(fallback = "") String q,                // absent: "", not null
                @UiQuery(fallback = "20") int size) { ... }      // absent or empty: 20

@UiPost("/{id}/files")
UiPatch attach(@UiPath("id") UUID agentId,
               @UiUploaded("attachment") List<UiUploadedFile> attachments,          // only this field
               @UiUploaded(value = "avatar", required = true) UiUploadedFile avatar) { ... }  // none: 400
```

| | Default | To change it |
|---|---|---|
| Body | Required. | `@UiBody(required = false)` |
| Query value | Optional. | `@UiQuery(required = true)`, or `@UiQuery(fallback = "...")` |
| Upload | Optional, files of every field. | `@UiUploaded("field")`, `@UiUploaded(required = true)` |

A fallback is written as text and read like a value from the query string. The
annotation is called `@UiUploaded` because `UiUpload` is the upload field of the
UI model, and an endpoint class usually imports both packages; `@UiRequestHeader`
is not `@UiHeader` for the same reason.

A method returns `UiPage`, `Optional<UiPage>` (empty becomes "not found"),
`UiPatch` or `UiResponse`. It may throw; `router.onError` applies as usual.

Streams and downloads are attributes of the verb annotation:

```java
@UiPost(value = "/{name}/run", stream = true)
UiResponse run(String name, Prompt prompt) {
    return UiResponse.stream(sink -> { ... });
}

@UiGet(value = "/export", download = true)
UiResponse export() {
    return UiResponse.file(...);
}
```

### One method, several paths

A verb annotation takes more than one path. The method then answers the same
call at each of them, as a screen that is loaded at its own address and
redrawn by the SPA from an `/api` twin:

```java
@UiEndpoint("/registry")
public class RegistryEndpoints {

    @UiGet({"", "/api"})
    UiPage list() { ... }

    @UiDelete({"/{id}", "/api/{id}"})
    UiPatch delete(String id) { ... }
}
```

Every path is joined to the class's, and every path of a method has the same
`{values}`. The routes class names the first path only: `RegistryRoutes.LIST`
is `GET /registry`, and the trigger methods build that address; the binding
answers all of them. A path is joined without a trailing slash, so `""` and
`"/"` are one address and cannot both be given.

### Host values

Some values only the host knows: who is calling, which tenant. The host puts
them into the request; a method asks for them with `@UiValue`. Given by type
and as a supplier, such a value is worked out **only when a method asks for
it**, and once. A route that never asks who is calling then also works for a
signed-out call:

```java
@Bean
UiRequestCustomizer caller(UserResolver users) {
    return (http, request) -> request.value(UserId.class, () -> users.require(http));
}

@UiPost("/{name}/tags")
UiPatch tag(String name, Map<String, Object> body, @UiValue UserId caller) { ... }
```

What the supplier throws reaches the caller like any exception of the method:
through `router.onError`, or on to the host.

## Buttons: the typed trigger methods

For each endpoint method the generated class has a method of the same name. Its
parameters are the path values, in the order they appear in the path, followed
by the `@UiQuery` values. The compiler checks number and type.

```java
UiAction.danger("delete", "Delete")
        .confirm("Delete agent " + agent.name() + "?")
        .onClick(AgentRoutes.delete(agent.name()));

// GET /agents?q=bill — a null query value is left out
UiAction.secondary("search", "Search").onClick(AgentRoutes.list("bill", null));
```

### Sending a form along

The body of a call does not exist when the page is built; it is typed into the
browser. So for a method that reads a body, the trigger method takes **the node
whose values are sent** — by id or as the node itself:

```java
UiForm form = UiForm.of("agent-form", "New agent")
        .field(UiField.text("name", "Name", "").asEditable());

form.action(UiAction.primary("save", "Save").onClick(AgentRoutes.save(form)));          // the node
form.action(UiAction.primary("save", "Save").onClick(AgentRoutes.save("agent-form")));  // its id
```

Both produce the same trigger. Passing the node rules out a mistyped id. The
payload comes first, then path and query values: `AgentRoutes.run(form, agent.name())`.

### A button in a table row

A table declares one action as a template; the client fills in each row's `id`.
Every route with a path value therefore also gets a method ending in `Row`. The
row supplies the **last** path value, you pass the others:

```java
UiTable.of("agents", "Agents")
        .column(UiColumn.text("name", "Name"))
        .row(Map.of("id", "billing", "name", "billing"))
        .row(Map.of("id", "support", "name", "support"))
        .rowAction(UiAction.secondary("open", "Open").onClick(AgentRoutes.detailRow()))
        .rowAction(UiAction.danger("delete", "Delete").onClick(AgentRoutes.deleteRow()));

// DELETE /agents/{agent}/tools/{tool}: the row is the tool
.rowAction(UiAction.danger("remove", "Remove").onClick(ToolRoutes.removeRow(agent.name())));
```

### Links

The route constants are ordinary `UiRoute`s, so everything from
[Building triggers from routes](./endpoints.md#building-triggers-from-routes)
still applies, for instance to get a url for a link:

```java
String href = AgentRoutes.DETAIL.url(agent.name());
```

## Mounting the routes

**Spring Boot.** Make the class a bean. The adapter finds every `@UiEndpoint`
class through a list the processor writes into `META-INF/services`, asks Spring
for its beans and binds them. No classpath scanning, no configuration.

```java
@Component
@UiEndpoint("/agents")
public class AgentEndpoints { ... }
```

**JDK server, tests, anything else.** Bind an instance yourself:

```java
var router = new UiRouter()
        .add(AgentBinding.bind(new AgentEndpoints(pages)));

UiHttpServer.on(router).port(8080).start();
```

A test dispatches through the same router; see
[Testing without HTTP](./endpoints.md#testing-without-http).

## What the generated classes look like

```java
public final class AgentRoutes {

    public static final UiRoute LIST = UiRoute.get("/agents");
    public static final UiRoute DETAIL = UiRoute.get("/agents/{name}");
    public static final UiRoute SAVE = UiRoute.post("/agents");
    public static final UiRoute DELETE = UiRoute.delete("/agents/{name}");

    public static UiTrigger list(String q, Integer page) {
        return LIST.to().query("q", q).query("page", page).trigger();
    }

    public static UiTrigger detail(String name) {
        return DETAIL.to(name).trigger();
    }

    public static UiTrigger detailRow() {
        return DETAIL.to(UiRoute.ROW_ID).trigger();
    }

    public static UiTrigger save(String payloadNodeId) {
        return SAVE.to().payload(payloadNodeId).trigger();
    }

    public static UiTrigger save(UiNode payload) {
        return save(payload.getId());
    }

    // delete(String name), deleteRow() ...
}
```

```java
public final class AgentBinding implements UiEndpointBinding<AgentEndpoints> {

    public static UiEndpoints bind(AgentEndpoints target) {
        return router -> {
            router.handle(AgentRoutes.LIST, r -> UiResponse.page(target.list(r.query("q"), r.query("page", int.class))));
            router.handle(AgentRoutes.DETAIL, r -> UiResponse.page(target.detail(r.path("name"))));
            router.handle(AgentRoutes.SAVE, r -> UiResponse.patch(target.save(r.body(AgentForm.class))));
            router.handle(AgentRoutes.DELETE, r -> UiResponse.patch(target.delete(r.path("name"))));
        };
    }

    // type() and endpoints(target): how Spring finds and binds the class
}
```

## What the compiler reports

Mistakes surface when you compile, on the method or parameter concerned:

- a `{value}` in the path with no parameter of that name and none annotated
  `@UiPath` with it; a `@UiPath` that names a value the path does not have
- a `@UiQuery` that is both required and has a fallback, or a fallback that
  does not read as the parameter's number type
- `@UiUploaded` on something that is not an uploaded file, `@UiRequestHeader`
  on something that is not a `String` or `Optional<String>`
- a parameter the processor cannot place: a `String` or number that is neither
  in the path nor annotated
- more than one parameter that would be read from the body
- a return type other than the four above
- the same verb and path on two methods, or two endpoint methods with the same
  name (the constant and the trigger method are named after it)
- two paths of one method that name the same address, or that do not have the
  same `{values}`
- a private or static endpoint method

Endpoint methods can be package-private: the generated class lives in the same
package.

## See also

- **[Endpoints](./endpoints.md)**: the framework underneath: requests,
  responses, filters, streaming, the Spring and JDK adapters.
- **[File explorer demo](./file-explorer-demo.md)**: `FileExplorerEndpoints` is
  written with these annotations.
