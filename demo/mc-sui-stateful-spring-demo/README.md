# mc-sui-stateful-spring-demo

A skeleton: how stateful views are wired under Spring Boot. One page — a
customer table with an edit dialog, the dialog's form bound two-way to a bean
and checked by its Bean Validation annotations — and one configuration class,
`StatefulViewConfiguration`, that holds every piece of wiring, one bean each.
For what the views can do, see `demo/mc-sui-stateful-demo` and the
[stateful views docs](../../website/docs/semantic-ui/stateful-views.md).

```bash
mvn -pl demo/mc-sui-stateful-spring-demo -am install -DskipTests   # once
mvn -pl demo/mc-sui-stateful-spring-demo spring-boot:run            # http://localhost:9095/customers
mvn -pl demo/mc-sui-stateful-spring-demo spring-boot:run -Dspring-boot.run.arguments=--server.port=9195
```

Open `/customers` in two tabs, edit a customer in one: the other follows by
push. Leave the email empty or misspell it and *Save* shows the annotation's
message under the field.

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
| `spaShell` | `UiAppShell` | a browser gets the page server-rendered plus the SPA bootstrap (`static/spa/spa-bootstrap.js`); push and the client state location need the SPA |
| `customerService` | `CustomerService` (`@Service`) | in-memory data, a plain Spring bean |

The page and its component are plain classes, not beans: the endpoint makes a
`CustomerPage` for every call through the factory. Spring's `ObjectMapper` is
handed to the endpoint, so pages are written the way Spring writes the rest.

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
