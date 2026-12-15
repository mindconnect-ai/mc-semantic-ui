package ai.mindconnect.ui.stateful;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Something a component tells its parent — saved, cancelled, picked. The
 * component declares it as a field, {@code final Event<Customer> saved = event();},
 * fires it from one of its listeners, {@code saved.fire(customer)}, and the
 * parent listens once, where it creates the component:
 * {@code on(editor.saved, (model, customer) -> model.editing = null)}. The
 * parent's listener gets the parent's model of the mount that fired.
 */
public final class Event<T> {

    private record Listener<P, T>(SuiStatefulPart<P> owner, BiConsumer<P, T> action) {
        @SuppressWarnings("unchecked")
        void accept(Object model, T value) {
            action.accept((P) model, value);
        }
    }

    private final SuiComponent<?> source;
    private final List<Listener<?, T>> listeners = new ArrayList<>();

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
        for (Listener<?, T> listener : List.copyOf(listeners)) {
            if (mount.parent == null || listener.owner() != mount.parent.part) {
                throw new IllegalStateException(listener.owner().getClass().getSimpleName() + " listens to "
                        + source.getClass().getSimpleName() + ", but the component was mounted by "
                        + (mount.parent == null ? "nobody" : mount.parent.describe()));
            }
            listener.accept(mount.parent.model, value);
        }
    }

    <P> void listen(SuiStatefulPart<P> owner, BiConsumer<P, T> action) {
        listeners.add(new Listener<>(owner, Objects.requireNonNull(action, "listener")));
    }
}
