package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.model.UiTrigger;
import ai.mindconnect.ui.stateful.push.InMemoryPushBus;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The push connections of one node: who hears a topic, how often, and who is let go. */
class PushBrokerTest {

    /** A sink that writes down what it was sent; {@code failing} plays a client that has gone. */
    static final class RecordingSink implements UiEventSink {
        final List<String> events = new CopyOnWriteArrayList<>();
        final List<Runnable> whenClosed = new ArrayList<>();
        boolean failing;
        boolean closed;

        @Override
        public void send(String event, Object data) {
            if (failing) {
                close();
                return;
            }
            if (!closed) events.add(event);
        }

        @Override
        public void send(String event, long id, Object data) {
            send(event, data);
        }

        @Override
        public void heartbeat() {
            send(null, "");
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            closed = true;
            whenClosed.forEach(Runnable::run);
        }

        @Override
        public synchronized void onClose(Runnable callback) {
            if (closed) callback.run();
            else whenClosed.add(callback);
        }

        long triggers() {
            return events.stream().filter(UiEventSink.TRIGGER_EVENT::equals).count();
        }
    }

    /** A clock the test moves. */
    static final class MovableClock extends Clock {
        Instant now = Instant.parse("2026-12-13T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static final UiTrigger REFRESH = UiTrigger.api("POST", "/sui/s/p/sui-page/refresh");

    private final InMemoryPushBus bus = new InMemoryPushBus();
    private final MovableClock clock = new MovableClock();
    private final PushBroker broker = new PushBroker(bus, Runnable::run, clock);

    private RecordingSink connect(String pageId, String... topics) {
        var sink = new RecordingSink();
        broker.connect(pageId, Set.of(topics), REFRESH, sink);
        return sink;
    }

    @Test
    void aTopicReachesThePagesSubscribedToItOnly() {
        var products = connect("a", "products");
        var orders = connect("b", "orders");
        var both = connect("c", "orders", "products");

        bus.publish("products");

        assertThat(products.events).containsExactly(UiEventSink.TRIGGER_EVENT, UiEventSink.DONE_EVENT);
        assertThat(orders.events).isEmpty();
        assertThat(both.triggers()).isEqualTo(1);
    }

    @Test
    void publishingWithNobodyConnectedDoesNothing() {
        bus.publish("products");

        assertThat(broker.connections()).isZero();
    }

    @Test
    void publishesBeforeThePageRefreshedAreOneSignal_andGoOutOnceItHas() {
        var page = connect("a", "products", "orders");

        bus.publish("products");
        bus.publish("products");
        bus.publish("orders");
        assertThat(page.triggers()).isEqualTo(1);

        broker.refreshed("a");
        assertThat(page.triggers()).as("what came in meanwhile, as one more signal").isEqualTo(2);

        broker.refreshed("a");
        assertThat(page.triggers()).as("nothing waited").isEqualTo(2);
        bus.publish("orders");
        assertThat(page.triggers()).isEqualTo(3);
    }

    @Test
    void aPageThatNeverRefreshesIsToldAgainAfterTheWait() {
        var page = connect("a", "products");
        bus.publish("products");
        bus.publish("products");

        clock.now = clock.now.plus(PushBroker.REFRESH_WAIT.minusSeconds(1));
        broker.tick();
        assertThat(page.triggers()).isEqualTo(1);

        clock.now = clock.now.plus(Duration.ofSeconds(2));
        broker.tick();
        assertThat(page.triggers()).isEqualTo(2);
    }

    @Test
    void aClosedOrGoneConnectionIsDropped() {
        var closed = connect("a", "products");
        var gone = connect("b", "products");
        closed.close();
        gone.failing = true;

        broker.tick();   // the heartbeat finds the client gone

        assertThat(broker.connections()).isZero();
        bus.publish("products");
        assertThat(closed.events).isEmpty();
    }

    @Test
    void aNewRenderChangesWhatThePageHears() {
        var page = connect("a", "order-1");

        broker.update("a", Set.of("order-2"));
        bus.publish("order-1");
        assertThat(page.triggers()).isZero();
        bus.publish("order-2");
        assertThat(page.triggers()).isEqualTo(1);
    }

    @Test
    void manyPublishersAndConnectionsAtOnce() throws Exception {
        ExecutorService delivery = Executors.newVirtualThreadPerTaskExecutor();
        var shared = new PushBroker(bus, delivery, clock);
        int pages = 50;
        List<RecordingSink> sinks = new ArrayList<>();
        for (int i = 0; i < pages; i++) {
            var sink = new RecordingSink();
            shared.connect("p" + i, Set.of("products"), REFRESH, sink);
            sinks.add(sink);
        }
        var start = new CountDownLatch(1);
        var threads = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) {
            threads.execute(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (int i = 0; i < 200; i++) bus.publish("products");
            });
        }
        // Pages come and go while the publishers run.
        threads.execute(() -> {
            for (int i = 0; i < 100; i++) {
                var sink = new RecordingSink();
                shared.connect("short" + i, Set.of("products"), REFRESH, sink);
                sink.close();
            }
        });
        start.countDown();
        threads.shutdown();
        assertThat(threads.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        delivery.shutdown();
        assertThat(delivery.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        assertThat(shared.connections()).isEqualTo(pages);
        // 1600 publishes, no page refreshed: one signal each.
        assertThat(sinks).allSatisfy(sink -> assertThat(sink.triggers()).isEqualTo(1));
    }
}
