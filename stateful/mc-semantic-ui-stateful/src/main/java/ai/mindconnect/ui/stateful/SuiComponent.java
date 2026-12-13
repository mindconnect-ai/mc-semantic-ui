package ai.mindconnect.ui.stateful;

/**
 * A part of a page with its own state and listeners, usable in several views
 * and several times on one page. A view (or another component) places it with
 * {@code child(name, state, component)} while rendering:
 *
 * <pre>{@code
 * public class ProductEditor extends SuiComponent<ProductEditor.State> {
 *
 *     public static class State { Map<String, String> draft = new LinkedHashMap<>(); String error; }
 *
 *     private Runnable saved = () -> {};
 *
 *     public ProductEditor onSaved(Runnable listener) { this.saved = listener; return this; }
 *
 *     @Override protected UiNode render(State s) {
 *         return UiForm.of(id("form"), null)
 *             .field(UiField.text(id("name"), "Name", s.draft.get("name")).asEditable())
 *             .action(on(UiAction.primary(id("save"), "Save")).click(e -> {
 *                 s.draft.put("name", e.value("name"));
 *                 saved.run();
 *             }));
 *     }
 * }
 *
 * // in the parent's render, with `ProductEditor.State editor` a field of the parent's state:
 * page.child(child("editor", s.editor, new ProductEditor().onSaved(() -> s.editor = null)));
 * }</pre>
 *
 * <p><b>State</b> is a field of the parent's state, so the page keeps one JSON
 * tree; the parent creates it (a {@code null} state is an error) and drops it
 * to remove the component. <b>Ids</b> go through {@link #id(String)}:
 * {@code id("save")} is {@code "editor.save"} here, {@code "editor.line-7.save"}
 * a level deeper. A field's id is also its form name; the component's handlers
 * read it back by the local name, {@code e.value("name")}. <b>Upwards</b>, a
 * component reports through plain callbacks the parent sets while it builds
 * the component — it is made fresh in every render. {@link #on}, {@link #onRow},
 * {@link #dialog}, {@link #toast}, {@link #navigate} and {@link #context} mean
 * what they mean in a {@link SuiView}.
 */
public abstract class SuiComponent<S> extends SuiStatefulPart<S> {

    protected SuiComponent() {
    }
}
