package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiNode;

import java.util.Objects;

/**
 * A part of a page with listeners of its own, rendering a part of its
 * parent's model. Create it once, as a field of the view or of another
 * component — it holds collaborators, never data —, and mount it in the
 * parent's render with the part of the model it shows:
 *
 * <pre>{@code
 * class Counter extends SuiComponent<Counter.Model> {
 *     static class Model { int count; }
 *     final Event<Integer> reachedTen = event();
 *
 *     @Override protected UiNode render(Model model) {
 *         return UiStack.of(
 *             UiText.of("Count: " + model.count),
 *             on(UiAction.secondary("+1")).click(e -> { if (++model.count == 10) reachedTen.fire(model.count); }));
 *     }
 * }
 *
 * // in the page's render: created where it is used, mounted twice, listened to next to it
 * var counter = new Counter();
 * on(counter.reachedTen, count -> model.message = "Ten!");
 * return UiStack.of(counter.of(model.apples), counter.of(model.pears));
 * }</pre>
 *
 * <p><b>Ids</b>: the mount's place in the parent's model is the component's id
 * prefix — {@code apples}, {@code pears} — and every id in its tree gets it,
 * so it never clashes with a second mount. Its listeners read values under
 * their local names. <b>Upwards</b>, the component fires {@link Event}s.
 * {@link #on}, {@link #onRow}, {@link #form}, {@link #table}, {@link #dialog},
 * {@link #toast}, {@link #navigate} and {@link #context} mean what they mean
 * in a {@link SuiView}.
 */
public abstract class SuiComponent<M> extends SuiStatefulPart<M> {

    protected SuiComponent() {
    }

    /**
     * Renders this component with {@code part} — an object of the parent's
     * model, found there by identity: its field name, list index or map key
     * becomes the id prefix. {@code null} renders nothing (and returns
     * {@code null}). A value — a string, a number — or an object the model
     * holds at two places cannot be found: name the mount with
     * {@link #of(String, Object)}.
     */
    public final UiNode of(M part) {
        if (part == null) return null;
        Mount parent = parentMount();
        String path = parent.pathOf(part, getClass().getSimpleName() + ".of(...)",
                "of(\"name\", part)");
        if (path.isEmpty()) {
            throw new IllegalArgumentException(getClass().getSimpleName() + ".of(...) got " + parent.describe()
                    + "'s whole model — mount a part of it, or name the mount: of(\"name\", part)");
        }
        return mount(parent, path, part);
    }

    /**
     * {@link #of(Object)} under a name of the caller's choosing — for a part
     * the model does not hold at one place by itself: a value, an item of a
     * list whose order changes (name it after its id: {@code "line-" + line.id()}).
     */
    public final UiNode of(String name, M part) {
        if (part == null) return null;
        Objects.requireNonNull(name, "name");
        for (String segment : name.split("\\.", -1)) {
            if (!ModelPaths.SEGMENT.matcher(segment).matches()) {
                throw new IllegalArgumentException("a mount name is made of letters, digits, '-' and '_', got \"" + name + "\"");
            }
        }
        return mount(parentMount(), name, part);
    }

    /** An event this component fires to its parent: {@code final Event<Customer> saved = event();}. */
    protected final <T> Event<T> event() {
        return new Event<>(this);
    }

    private Mount parentMount() {
        SuiView<?> page = RENDERING.get();
        Mount parent = page == null ? null : page.topMount();
        if (parent == null) {
            throw new IllegalStateException(getClass().getSimpleName()
                    + ".of(...) mounts the component while a parent renders — call it in render");
        }
        return parent;
    }

    /** Mounts this component as the content of dialog {@code name}, with the model it was opened with. */
    final UiNode mountInDialog(Mount parent, String name, Object model) {
        adopt();
        Mount mount = new Mount(this, model, name, parent);
        UiNode root = renderAt(mount);
        parent.childMounted(root, mount.prefix);
        return root;
    }

    private void adopt() {
        SuiView<?> page = RENDERING.get();
        if (page() == null) {
            becomePage(page);
        } else if (page() != page) {
            throw new IllegalStateException(getClass().getSimpleName() + " belongs to another page — "
                    + "create components in the render that mounts them");
        }
    }

    private UiNode mount(Mount parent, String path, M part) {
        adopt();
        Mount mount = new Mount(this, part, parent.id(path), parent);
        UiNode root = renderAt(mount);
        parent.childMounted(root, mount.prefix);
        return root;
    }
}
