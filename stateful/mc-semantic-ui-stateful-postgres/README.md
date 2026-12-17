# mc-semantic-ui-stateful-postgres

> **Experimental.** The API, the wire format and the stored view state may
> change in any release.

A `ViewStateStore` for [stateful views](../mc-semantic-ui-stateful/README.md)
in one PostgreSQL table: every node of a cluster on the same table serves
every instance, and the instances survive a restart.

Plain JDBC on the application's `javax.sql.DataSource` — no Spring, no JPA, no
pool of its own, no migration tool. The application brings the PostgreSQL
driver and the pool.

```java
var store = new PostgresViewStateStore(dataSource);          // table sui_view_instance
store.createSchema();                                         // or the DDL below in your migrations
var views = new SuiViewEndpoint(SuiViewSettings.defaults(), store, mapper)
        .register(CounterPage::new);
```

## The table

Nothing is created behind your back: `createSchema()` runs the statements
below when you call it and leaves an existing table alone. Projects with
Flyway or Liquibase put the same DDL in a migration instead
(`store.schema()` returns it for another table name).

```sql
CREATE TABLE IF NOT EXISTS sui_view_instance (
    id                  text PRIMARY KEY,
    route               text,
    view_class          text,
    owner               text,
    version             bigint NOT NULL,
    state_json          text,
    page_json           text,
    pending_toasts_json text,
    created_at          timestamptz,
    touched_at          timestamptz);
CREATE INDEX IF NOT EXISTS sui_view_instance_touched_at       ON sui_view_instance (touched_at);
CREATE INDEX IF NOT EXISTS sui_view_instance_owner_touched_at ON sui_view_instance (owner, touched_at DESC);
```

A different table: `new PostgresViewStateStore(dataSource, "my_views")` — a
plain identifier of at most 40 characters, found through the `search_path`.

State, page and toasts are `text`, not `jsonb`: nothing queries inside them,
`text` stores them as they are (no parse and re-encode on every event) and
PostgreSQL compresses large values all the same.

## How it behaves

- Every method is one statement on a connection of its own; a pool that hands
  out connections without auto-commit gets a commit.
- `update` is `UPDATE … WHERE id = ? AND version = ?`; no row updated is a
  `VersionConflictException`, which the engine answers by applying the event
  once more against the fresh state. Two nodes racing from one version: one
  wins.
- `expireIdle` and `trimOwner` are one `DELETE` each, on the two indexes.
  The engine calls `expireIdle` on the next request after every
  `reapInterval`, on every node; that is harmless, the deletes simply overlap.
- Timestamps are kept to the microsecond.
- Any `SQLException` comes out as a `StatefulException`; a duplicate id on
  `insert` as an `IllegalStateException`.

## Sizing

Each open browser tab is one row, and it carries the last page the tab got
(`page_json`) next to the state — a large table view can mean tens of
kilobytes per tab. `maxInstancesPerOwner` (default 50) and the idle timeout
(default 30 minutes) bound the table.

## Tests

The tests run against a real PostgreSQL given by `SUI_JDBC_TEST_URL`,
`SUI_JDBC_TEST_USER` and `SUI_JDBC_TEST_PASSWORD` (default
`jdbc:postgresql://localhost:5433/postgres`, `postgres`, `test`). Each run
creates a table of its own and drops it; without a database every test is
skipped.
