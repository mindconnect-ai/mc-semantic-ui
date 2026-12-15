package ai.mindconnect.ui.stateful;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Something a component tells the part that mounts it — saved, cancelled,
 * picked. The component declares it as a field,
 * {@code final Event<Customer> saved = event();}, and fires it from one of its
 * listeners, {@code saved.fire(customer)}. The parent listens where it creates
 * the component, in its render: {@code on(editor.saved, customer -> …)}; the
 * listener closes over the parent's model like any click listener.
 */
public final class Event<T> {

    private record Listener<T>(Mount mount, Consumer<T> action) {
    }

    private final SuiComponent<?> source;
    private final List<Listener<T>> listeners = new ArrayList<>();

    Event(SuiComponent<?> source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    /**
     * Tells the parent. Only from a listener of the component that declares
     * this event — never while rendering; with no parent listening, nothing
     * happens.
     */
    public void fire(T value) {
        if (SuiStatefulPart.RENDERING.get() != null) {
            throw new IllegalStateException("an event fired while rendering: render shows the model, "
                    + "fire events from listeners");
        }
        Mount mount = SuiStatefulPart.HANDLING.get();
        while (mount != null && mount.part != source) mount = mount.parent;
        if (mount == null) {
            throw new IllegalStateException(source.getClass().getSimpleName()
                    + "'s event is fired from outside its listeners — fire it from a listener the component bound");
        }
        for (Listener<T> listener : List.copyOf(listeners)) {
            SuiStatefulPart.runAs(listener.mount(), () -> listener.action().accept(value));
        }
    }

    void listen(Mount mount, Consumer<T> action) {
        listeners.add(new Listener<>(mount, Objects.requireNonNull(action, "listener")));
    }
}
