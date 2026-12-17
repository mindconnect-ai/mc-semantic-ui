package ai.mindconnect.ui.stateful.push;

import java.util.function.Consumer;

/**
 * Carries a published topic to the nodes that have pages open on it. The
 * engine of every node listens with {@link #subscribe}; the application calls
 * {@link #publish} on whichever node noticed the change.
 *
 * <p>{@link InMemoryPushBus} reaches the listeners of this JVM only, so a page
 * connected to another node of a cluster hears nothing. A cluster plugs in a
 * bus over something every node shares (a database's notifications, a message
 * broker) that hands each topic to every node's listeners.
 */
public interface PushBus {

    /** Announces that what {@code topic} names has changed. Must not block on the listeners. */
    void publish(String topic);

    /** Adds a listener that is told every topic published, on whatever thread delivers it. */
    void subscribe(Consumer<String> listener);
}
