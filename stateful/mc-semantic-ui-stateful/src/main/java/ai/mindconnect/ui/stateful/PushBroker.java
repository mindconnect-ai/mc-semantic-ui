package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.model.UiTrigger;
import ai.mindconnect.ui.stateful.push.PushBus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The open push connections of this node: which page each belongs to, which
 * topics that page's last render declared, and the sink to tell it on.
 *
 * <p>A topic published on the {@link PushBus} reaches every connection whose
 * page declared it, as a trigger event asking the page to fire its refresh
 * event — the page then fetches its own patch. Never on the publisher's
 * thread: each signal goes out on the delivery executor, so a slow client
 * holds up nobody. Topics published while a page has been told but has not
 * refreshed yet wait and go out as one signal once it has; if the refresh does
 * not come within {@link #REFRESH_WAIT}, they go out anyway.
 *
 * <p>A heartbeat every {@link #HEARTBEAT} keeps idle connections open and
 * finds those whose client has gone: writing to them fails, the sink closes,
 * and the connection is dropped.
 */
final class PushBroker {

    static final Duration HEARTBEAT = Duration.ofSeconds(20);
    static final Duration REFRESH_WAIT = Duration.ofSeconds(30);

    private final Executor delivery;
    private final Clock clock;
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
    private volatile ScheduledExecutorService heartbeats;

    PushBroker(PushBus bus, Clock clock) {
        this(bus, Executors.newVirtualThreadPerTaskExecutor(), clock);
    }

    PushBroker(PushBus bus, Executor delivery, Clock clock) {
        this.delivery = delivery;
        this.clock = clock;
        bus.subscribe(this::published);
    }

    /** Registers the open stream of page {@code pageId}; it is dropped when the sink closes. */
    void connect(String pageId, Set<String> topics, UiTrigger refresh, UiEventSink sink) {
        var connection = new Connection(pageId, topics, refresh, sink);
        connections.add(connection);
        sink.onClose(() -> connections.remove(connection));
        startHeartbeats();
    }

    /** The page rendered again and now declares {@code topics}. */
    void update(String pageId, Set<String> topics) {
        for (Connection connection : connections) {
            if (connection.pageId.equals(pageId)) connection.topics = Set.copyOf(topics);
        }
    }

    /** The page fired its refresh event: what waited for it goes out now. */
    void refreshed(String pageId) {
        for (Connection connection : connections) {
            if (connection.pageId.equals(pageId)) connection.refreshed();
        }
    }

    /** How many connections are open. */
    int connections() {
        return connections.size();
    }

    /** Heartbeats every connection, and sends what waited too long for a refresh. */
    void tick() {
        Instant now = clock.instant();
        for (Connection connection : connections) {
            delivery.execute(connection.sink::heartbeat);
            connection.giveUpWaiting(now);
        }
    }

    private void published(String topic) {
        for (Connection connection : connections) {
            if (connection.topics.contains(topic)) connection.signal();
        }
    }

    private void startHeartbeats() {
        if (heartbeats != null) return;
        synchronized (this) {
            if (heartbeats != null) return;
            heartbeats = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "sui-push-heartbeat");
                thread.setDaemon(true);
                return thread;
            });
            long every = HEARTBEAT.toMillis();
            heartbeats.scheduleAtFixedRate(this::tick, every, every, TimeUnit.MILLISECONDS);
        }
    }

    /** One open stream. */
    private final class Connection {

        final String pageId;
        final UiTrigger refresh;
        final UiEventSink sink;
        volatile Set<String> topics;
        /** A signal went out (or is on its way) and the page has not refreshed since. */
        private boolean told;
        private Instant toldAt;
        /** Something was published while {@link #told}. */
        private boolean pending;

        Connection(String pageId, Set<String> topics, UiTrigger refresh, UiEventSink sink) {
            this.pageId = pageId;
            this.topics = Set.copyOf(topics);
            this.refresh = refresh;
            this.sink = sink;
        }

        void signal() {
            synchronized (this) {
                if (told) {
                    pending = true;
                    return;
                }
                tell();
            }
            delivery.execute(this::send);
        }

        void refreshed() {
            synchronized (this) {
                told = false;
                if (!pending) return;
                tell();
            }
            delivery.execute(this::send);
        }

        void giveUpWaiting(Instant now) {
            synchronized (this) {
                if (!told || toldAt.plus(REFRESH_WAIT).isAfter(now)) return;
                if (!pending) {
                    told = false;
                    return;
                }
                tell();
            }
            delivery.execute(this::send);
        }

        /** Under the lock: a signal is about to go out. */
        private void tell() {
            told = true;
            pending = false;
            toldAt = clock.instant();
        }

        private void send() {
            sink.trigger(refresh);
            // Nothing is running on the page's side: the client should not show it as busy.
            sink.done();
        }
    }
}
