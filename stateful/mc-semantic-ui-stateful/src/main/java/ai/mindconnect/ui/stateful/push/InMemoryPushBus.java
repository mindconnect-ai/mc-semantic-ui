package ai.mindconnect.ui.stateful.push;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** A {@link PushBus} within one JVM: a topic reaches the listeners of this node, on the publisher's thread. */
public final class InMemoryPushBus implements PushBus {

    private final List<Consumer<String>> listeners = new CopyOnWriteArrayList<>();

    @Override
    public void publish(String topic) {
        Objects.requireNonNull(topic, "topic");
        for (Consumer<String> listener : listeners) listener.accept(topic);
    }

    @Override
    public void subscribe(Consumer<String> listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }
}
