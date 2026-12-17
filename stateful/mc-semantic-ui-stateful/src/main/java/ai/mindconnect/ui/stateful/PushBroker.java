package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.model.UiTrigger;
import ai.mindconnect.ui.stateful.push.PushBus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * The open push connections of this node: which page each belongs to, which
 * topics that page's last render listens to, and the sink to tell it on.
 *
 * <p>A topic published on the {@link PushBus} reaches every connection whose
 * page listens to it, as a trigger event naming the topic — the page fires it
 * and fetches its own patch. Never on the publisher's thread: each signal goes
 * out on the delivery executor, so a slow client holds up nobody. Per topic:
 * publishes while a page has been told about the topic but has not fired it
 * yet wait and go out as one signal once it has; if it does not come within
 * {@link #REFRESH_WAIT}, they go out anyway. Different topics never wait for
 * each other.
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
    void connect(String pageId, Set<String> topics, Function<String, UiTrigger> triggerOf, UiEventSink sink) {
        var connection = new Connection(pageId, topics, triggerOf, sink);
        connections.add(connection);
        sink.onClose(() -> connections.remove(connection));
        startHeartbeats();
    }

    /** The page rendered again and now listens to {@code topics}. */
    void update(String pageId, Set<String> topics) {
        for (Connection connection : connections) {
            if (connection.pageId.equals(pageId)) connection.topics = Set.copyOf(topics);
        }
    }

    /** The page fired the event of {@code topic}: what waited for it goes out now. */
    void refreshed(String pageId, String topic) {
        for (Connection connection : connections) {
            if (connection.pageId.equals(pageId)) connection.refreshed(topic);
        }
    }

    /** How many connections are open. */
    int connections() {
        return connections.size();
    }

    /** Heartbeats every connection, and sends what waited too long for its topic's event. */
    void tick() {
        Instant now = clock.instant();
        for (Connection connection : connections) {
            delivery.execute(connection.sink::heartbeat);
            connection.giveUpWaiting(now);
        }
    }

    private void published(String topic) {
        for (Connection connection : connections) {
            if (connection.topics.contains(topic)) connection.signal(topic);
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
        final Function<String, UiTrigger> triggerOf;
        final UiEventSink sink;
        volatile Set<String> topics;
        /** Per topic: told, since when, and whether more was published meanwhile. Guarded by {@code this}. */
        private final Map<String, Waiting> told = new HashMap<>();

        Connection(String pageId, Set<String> topics, Function<String, UiTrigger> triggerOf, UiEventSink sink) {
            this.pageId = pageId;
            this.topics = Set.copyOf(topics);
            this.triggerOf = triggerOf;
            this.sink = sink;
        }

        void signal(String topic) {
            synchronized (this) {
                Waiting waiting = told.get(topic);
                if (waiting != null) {
                    waiting.pending = true;
                    return;
                }
                tell(topic);
            }
            delivery.execute(() -> send(topic));
        }

        void refreshed(String topic) {
            synchronized (this) {
                Waiting waiting = told.remove(topic);
                if (waiting == null || !waiting.pending) return;
                tell(topic);
            }
            delivery.execute(() -> send(topic));
        }

        void giveUpWaiting(Instant now) {
            for (String topic : overdue(now)) delivery.execute(() -> send(topic));
        }

        private synchronized List<String> overdue(Instant now) {
            var resend = new ArrayList<String>();
            for (var it = told.entrySet().iterator(); it.hasNext(); ) {
                var entry = it.next();
                if (entry.getValue().since.plus(REFRESH_WAIT).isAfter(now)) continue;
                if (entry.getValue().pending) {
                    entry.setValue(new Waiting(clock.instant()));
                    resend.add(entry.getKey());
                } else {
                    it.remove();
                }
            }
            return resend;
        }

        /** Under the lock: a signal about {@code topic} is about to go out. */
        private void tell(String topic) {
            told.put(topic, new Waiting(clock.instant()));
        }

        private void send(String topic) {
            sink.trigger(triggerOf.apply(topic));
            // Nothing is running on the page's side: the client should not show it as busy.
            sink.done();
        }
    }

    private static final class Waiting {
        final Instant since;
        boolean pending;

        Waiting(Instant since) {
            this.since = since;
        }
    }
}
