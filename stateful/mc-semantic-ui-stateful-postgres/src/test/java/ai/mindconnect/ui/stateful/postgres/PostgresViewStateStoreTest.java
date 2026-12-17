package ai.mindconnect.ui.stateful.postgres;

import ai.mindconnect.ui.stateful.StatefulException;
import ai.mindconnect.ui.stateful.store.VersionConflictException;
import ai.mindconnect.ui.stateful.store.ViewInstance;
import ai.mindconnect.ui.stateful.store.ViewStateStore;
import ai.mindconnect.ui.stateful.store.ViewStateStoreContract;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The contract against a real PostgreSQL: {@code SUI_JDBC_TEST_URL},
 * {@code SUI_JDBC_TEST_USER} and {@code SUI_JDBC_TEST_PASSWORD}, by default
 * the test container on port 5433. Each run makes a table of its own and
 * drops it; without a database every test is skipped.
 */
class PostgresViewStateStoreTest extends ViewStateStoreContract {

    private static PGSimpleDataSource dataSource;
    private static String table;
    private static String unreachableBecause = "not answering";

    @BeforeAll
    static void connectAndCreateTable() {
        var source = new PGSimpleDataSource();
        source.setUrl(env("SUI_JDBC_TEST_URL", "jdbc:postgresql://localhost:5433/postgres"));
        source.setUser(env("SUI_JDBC_TEST_USER", "postgres"));
        source.setPassword(env("SUI_JDBC_TEST_PASSWORD", "test"));
        source.setConnectTimeout(3);
        try (Connection probe = source.getConnection()) {
            if (!probe.isValid(3)) return;
        } catch (SQLException unreachable) {
            unreachableBecause = unreachable.getMessage();
            return;
        }
        dataSource = source;
        table = "sui_view_instance_test_" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextInt());
        new PostgresViewStateStore(dataSource, table).createSchema();
    }

    @AfterAll
    static void dropTable() throws SQLException {
        if (table == null) return;
        execute("DROP TABLE IF EXISTS " + table);
    }

    @Override
    protected ViewStateStore newStore() {
        // Here rather than in @BeforeAll, so that every test is reported as skipped.
        assumeTrue(dataSource != null, "no test database: " + unreachableBecause);
        try {
            execute("DELETE FROM " + table);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return new PostgresViewStateStore(dataSource, table);
    }

    @Override
    protected ViewStateStore reopenedStore() {
        return new PostgresViewStateStore(dataSource, table);
    }

    @Test
    void createSchemaTwiceChangesNothing() {
        store.insert(instance("kept"));
        var again = new PostgresViewStateStore(dataSource, table);
        again.createSchema();
        again.createSchema();
        assertThat(again.load("kept")).contains(instance("kept"));
    }

    @Test
    void ofTwoNodesUpdatingFromOneVersionExactlyOneWins() throws Exception {
        List<ViewStateStore> nodes = List.of(new PostgresViewStateStore(dataSource, table),
                new PostgresViewStateStore(dataSource, table));
        nodes.get(0).insert(instance("shared"));
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            for (long version = 1; version <= 10; version++) {
                long expected = version;
                var start = new CountDownLatch(1);
                List<Future<String>> attempts = new ArrayList<>();
                for (int t = 0; t < 6; t++) {
                    ViewStateStore node = nodes.get(t % 2);
                    String name = "node" + (t % 2) + "-thread" + t;
                    attempts.add(pool.submit(() -> {
                        ViewInstance next = instance("shared");
                        next.setVersion(expected + 1);
                        next.setStateJson("{\"winner\":\"" + name + "\"}");
                        start.await();
                        try {
                            node.update(next, expected);
                            return name;
                        } catch (VersionConflictException lost) {
                            return null;
                        }
                    }));
                }
                start.countDown();
                List<String> winners = new ArrayList<>();
                for (Future<String> attempt : attempts) if (attempt.get() != null) winners.add(attempt.get());
                assertThat(winners).hasSize(1);
                for (ViewStateStore node : nodes) {
                    ViewInstance seen = node.load("shared").orElseThrow();
                    assertThat(seen.getVersion()).isEqualTo(expected + 1);
                    assertThat(seen.getStateJson()).contains(winners.get(0));
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aTableNameMustBeAPlainIdentifier() {
        for (String name : new String[]{"x; DROP TABLE y", "a.b", "\"quoted\"", "1abc", "", "a".repeat(41)}) {
            assertThatThrownBy(() -> new PostgresViewStateStore(dataSource, name)).as(name)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new PostgresViewStateStore(dataSource, "My_Table_2")).isNotNull();
    }

    @Test
    void aMissingTableIsAStatefulException() {
        var nowhere = new PostgresViewStateStore(dataSource, "sui_view_instance_never_created");
        assertThatThrownBy(() -> nowhere.load("x")).isInstanceOf(StatefulException.class)
                .hasCauseInstanceOf(SQLException.class);
    }

    private static void execute(String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String env(String name, String fallback) {
        return Objects.requireNonNullElse(System.getenv(name), fallback);
    }
}
