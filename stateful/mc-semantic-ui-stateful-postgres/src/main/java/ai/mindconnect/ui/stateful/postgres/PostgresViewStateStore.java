package ai.mindconnect.ui.stateful.postgres;

import ai.mindconnect.ui.stateful.StatefulException;
import ai.mindconnect.ui.stateful.store.VersionConflictException;
import ai.mindconnect.ui.stateful.store.ViewInstance;
import ai.mindconnect.ui.stateful.store.ViewStateStore;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A {@link ViewStateStore} in one PostgreSQL table, over plain JDBC on the
 * application's {@link DataSource}: every node of a cluster on the same table
 * serves every instance, and the instances survive a restart.
 *
 * <pre>{@code
 * var store = new PostgresViewStateStore(dataSource);
 * store.createSchema();   // once, or the DDL of the README in your own migrations
 * var views = new SuiViewEndpoint(SuiViewSettings.defaults(), store, mapper);
 * }</pre>
 *
 * <p>Each method is one statement. {@link #update} is compare-and-set on the
 * version in its {@code WHERE} clause, which PostgreSQL re-checks after
 * waiting for a concurrent writer of the row, so of two nodes updating from
 * the same version one wins and the other gets a
 * {@link VersionConflictException}. State, page and toasts are {@code text}:
 * nothing reads inside them, and they come back byte for byte. Timestamps are
 * {@code timestamptz}, kept to the microsecond.
 *
 * <p>The table is never created behind the application's back:
 * {@link #createSchema()} does it when called, and does nothing to a table
 * that exists.
 */
public class PostgresViewStateStore implements ViewStateStore {

    public static final String DEFAULT_TABLE = "sui_view_instance";

    /** Unquoted, so PostgreSQL folds it to lower case; short enough to name its indexes after it. */
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,39}");
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String COLUMNS =
            "id, route, view_class, owner, version, state_json, page_json, pending_toasts_json, created_at, touched_at";

    private final DataSource dataSource;
    private final String table;
    private final String selectSql;
    private final String insertSql;
    private final String updateSql;
    private final String versionSql;
    private final String touchSql;
    private final String deleteSql;
    private final String expireIdleSql;
    private final String trimOwnerSql;

    /** On the table {@value #DEFAULT_TABLE}. */
    public PostgresViewStateStore(DataSource dataSource) {
        this(dataSource, DEFAULT_TABLE);
    }

    /**
     * @param table a plain identifier (letters, digits, underscore; at most 40),
     *              found through the connection's {@code search_path}
     */
    public PostgresViewStateStore(DataSource dataSource, String table) {
        if (dataSource == null) throw new IllegalArgumentException("dataSource is required");
        if (table == null || !IDENTIFIER.matcher(table).matches()) {
            throw new IllegalArgumentException("not a plain table name: " + table);
        }
        this.dataSource = dataSource;
        this.table = table;
        this.selectSql = "SELECT " + COLUMNS + " FROM " + table + " WHERE id = ?";
        this.insertSql = "INSERT INTO " + table + " (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        this.updateSql = "UPDATE " + table + " SET route = ?, view_class = ?, owner = ?, version = ?, state_json = ?,"
                + " page_json = ?, pending_toasts_json = ?, created_at = ?, touched_at = ? WHERE id = ? AND version = ?";
        this.versionSql = "SELECT version FROM " + table + " WHERE id = ?";
        this.touchSql = "UPDATE " + table + " SET touched_at = ? WHERE id = ?";
        this.deleteSql = "DELETE FROM " + table + " WHERE id = ?";
        this.expireIdleSql = "DELETE FROM " + table + " WHERE touched_at < ?";
        this.trimOwnerSql = "DELETE FROM " + table + " WHERE id IN (SELECT id FROM " + table
                + " WHERE owner = ? ORDER BY touched_at DESC NULLS LAST, id OFFSET ?)";
    }

    /** The statements {@link #createSchema()} runs; each is a no-op on what exists already. */
    public List<String> schema() {
        return List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + " id text PRIMARY KEY,"
                        + " route text,"
                        + " view_class text,"
                        + " owner text,"
                        + " version bigint NOT NULL,"
                        + " state_json text,"
                        + " page_json text,"
                        + " pending_toasts_json text,"
                        + " created_at timestamptz,"
                        + " touched_at timestamptz)",
                "CREATE INDEX IF NOT EXISTS " + table + "_touched_at ON " + table + " (touched_at)",
                "CREATE INDEX IF NOT EXISTS " + table + "_owner_touched_at ON " + table + " (owner, touched_at DESC)");
    }

    /** Creates the table and its indexes unless they exist. */
    public void createSchema() {
        run("create the schema", connection -> {
            try (Statement statement = connection.createStatement()) {
                for (String sql : schema()) statement.execute(sql);
            }
            return null;
        });
    }

    @Override
    public Optional<ViewInstance> load(String id) {
        if (id == null) return Optional.empty();
        return run("load " + id, connection -> {
            try (PreparedStatement select = connection.prepareStatement(selectSql)) {
                select.setString(1, id);
                try (ResultSet row = select.executeQuery()) {
                    return row.next() ? Optional.of(instanceOf(row)) : Optional.<ViewInstance>empty();
                }
            }
        });
    }

    @Override
    public void insert(ViewInstance instance) {
        run("insert " + instance.getId(), connection -> {
            try (PreparedStatement insert = connection.prepareStatement(insertSql)) {
                insert.setString(1, instance.getId());
                insert.setString(2, instance.getRoute());
                insert.setString(3, instance.getViewClass());
                insert.setString(4, instance.getOwner());
                insert.setLong(5, instance.getVersion());
                insert.setString(6, instance.getStateJson());
                insert.setString(7, instance.getPageJson());
                insert.setString(8, instance.getPendingToastsJson());
                setTimestamp(insert, 9, instance.getCreatedAt());
                setTimestamp(insert, 10, instance.getTouchedAt());
                insert.executeUpdate();
            } catch (SQLException e) {
                if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                    throw new IllegalStateException("view instance " + instance.getId() + " exists already", e);
                }
                throw e;
            }
            return null;
        });
    }

    @Override
    public void update(ViewInstance instance, long expectedVersion) {
        String id = instance.getId();
        run("update " + id, connection -> {
            try (PreparedStatement update = connection.prepareStatement(updateSql)) {
                update.setString(1, instance.getRoute());
                update.setString(2, instance.getViewClass());
                update.setString(3, instance.getOwner());
                update.setLong(4, instance.getVersion());
                update.setString(5, instance.getStateJson());
                update.setString(6, instance.getPageJson());
                update.setString(7, instance.getPendingToastsJson());
                setTimestamp(update, 8, instance.getCreatedAt());
                setTimestamp(update, 9, instance.getTouchedAt());
                update.setString(10, id);
                update.setLong(11, expectedVersion);
                if (update.executeUpdate() == 1) return null;
            }
            // Lost: read what is there for the message only.
            try (PreparedStatement select = connection.prepareStatement(versionSql)) {
                select.setString(1, id);
                try (ResultSet row = select.executeQuery()) {
                    throw new VersionConflictException(id, expectedVersion, row.next() ? row.getLong(1) : -1);
                }
            }
        });
    }

    @Override
    public void touch(String id, Instant at) {
        if (id == null) return;
        run("touch " + id, connection -> {
            try (PreparedStatement touch = connection.prepareStatement(touchSql)) {
                setTimestamp(touch, 1, at);
                touch.setString(2, id);
                return touch.executeUpdate();
            }
        });
    }

    @Override
    public void delete(String id) {
        if (id == null) return;
        run("delete " + id, connection -> {
            try (PreparedStatement delete = connection.prepareStatement(deleteSql)) {
                delete.setString(1, id);
                return delete.executeUpdate();
            }
        });
    }

    @Override
    public int expireIdle(Instant idleBefore) {
        return run("expire idle instances", connection -> {
            try (PreparedStatement expire = connection.prepareStatement(expireIdleSql)) {
                setTimestamp(expire, 1, idleBefore);
                return expire.executeUpdate();
            }
        });
    }

    @Override
    public int trimOwner(String owner, int keep) {
        if (owner == null || keep < 0) return 0;
        return run("trim the instances of an owner", connection -> {
            try (PreparedStatement trim = connection.prepareStatement(trimOwnerSql)) {
                trim.setString(1, owner);
                trim.setInt(2, keep);
                return trim.executeUpdate();
            }
        });
    }

    // ── jdbc ───────────────────────────────────────────────────────────────

    private interface Work<T> {
        T on(Connection connection) throws SQLException;
    }

    /** Runs one unit of work on a connection of its own, committing it when the pool hands out manual commit. */
    private <T> T run(String what, Work<T> work) {
        try (Connection connection = dataSource.getConnection()) {
            boolean manualCommit = !connection.getAutoCommit();
            try {
                T result = work.on(connection);
                if (manualCommit) connection.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                if (manualCommit) connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new StatefulException("view state store on table " + table + ": cannot " + what, e);
        }
    }

    private static ViewInstance instanceOf(ResultSet row) throws SQLException {
        var v = new ViewInstance();
        v.setId(row.getString("id"));
        v.setRoute(row.getString("route"));
        v.setViewClass(row.getString("view_class"));
        v.setOwner(row.getString("owner"));
        v.setVersion(row.getLong("version"));
        v.setStateJson(row.getString("state_json"));
        v.setPageJson(row.getString("page_json"));
        v.setPendingToastsJson(row.getString("pending_toasts_json"));
        v.setCreatedAt(instant(row.getObject("created_at", OffsetDateTime.class)));
        v.setTouchedAt(instant(row.getObject("touched_at", OffsetDateTime.class)));
        return v;
    }

    private static void setTimestamp(PreparedStatement statement, int index, Instant instant) throws SQLException {
        if (instant == null) statement.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        else statement.setObject(index, instant.atOffset(ZoneOffset.UTC));
    }

    private static Instant instant(OffsetDateTime timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
