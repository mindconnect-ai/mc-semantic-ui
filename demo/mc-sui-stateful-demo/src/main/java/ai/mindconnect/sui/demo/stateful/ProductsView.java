package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiColumn;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiLink;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTable;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.model.UiTrigger;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;

import java.util.Map;
import java.util.UUID;

/**
 * Product admin: search, pagination, an edit dialog, delete with confirm —
 * one view class with the listeners next to the nodes they belong to, the
 * form in the dialog a {@link ProductEditor} component. Compare with the shop
 * demo's {@code ProductController} + four page classes doing the same with
 * one endpoint per action.
 */
@SuiRoute("/products")
public class ProductsView extends SuiView<ProductsView.State> {

    static final int PAGE_SIZE = 8;

    /** Everything that lives between requests. Plain JSON. */
    public static class State {
        String query = "";
        int page = 1;
        /** The edit dialog's form; {@code null} = closed. */
        ProductEditor.State editor;
    }

    private final ProductRepository products;

    public ProductsView(ProductRepository products) {
        this.products = products;
    }

    @Override
    protected State initialState(RouteParams params) {
        State s = new State();
        s.query = params.query("q", "");
        s.page = Math.max(1, params.queryInt("page", 1));
        return s;
    }

    @Override
    protected UiNode render(State s) {
        title("Products · stateful demo");
        if (s.editor != null) dialog(editDialog(s));

        UiForm search = UiForm.of("search", null)
                .field(UiField.text("q", "Search", s.query).asEditable().placeholder("name, sku or category"))
                .action(on(UiAction.primary("do-search", "Search")).click(e -> {
                    s.query = e.value("q", "");
                    s.page = 1;
                }))
                .action(on(UiAction.secondary("clear", "Clear")).click(e -> {
                    s.query = "";
                    s.page = 1;
                }));

        long total = products.count(s.query);
        int pages = (int) Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        if (s.page > pages) s.page = pages;

        UiTable table = UiTable.of("products", "Products (" + total + ")")
                .column(UiColumn.of("sku", "SKU"))
                .column(UiColumn.of("name", "Name"))
                .column(UiColumn.of("category", "Category"))
                .column(UiColumn.of("price", "Price"))
                .column(UiColumn.of("active", "Active"))
                .action(on(UiAction.primary("new", "New product")).click(e -> s.editor = ProductEditor.State.forNewProduct()))
                .rowAction(onRow(UiAction.secondary("edit", "Edit")).click(e ->
                        products.byId(UUID.fromString(e.rowId())).ifPresent(p -> s.editor = ProductEditor.State.forProduct(p))))
                .rowAction(onRow(UiAction.danger("delete", "Delete").confirm("Delete this product?")).click(e -> {
                    boolean gone = products.delete(UUID.fromString(e.rowId()));
                    toast(gone ? UiToast.success("Product deleted.") : UiToast.warn("Already gone."));
                }))
                .paginate(s.page, PAGE_SIZE, total);
        on(table).page(e -> s.page = Math.max(1, e.intValue("page", 1)));
        for (Product p : products.find(s.query, s.page, PAGE_SIZE)) {
            table.row(Map.of(
                    "id", p.id().toString(),
                    "sku", p.sku(),
                    "name", p.name(),
                    "category", p.category(),
                    "price", p.price().toPlainString(),
                    "active", p.active() ? "yes" : "no"));
        }

        return UiStack.of("products-page")
                .child(modeBar())
                .child(UiText.of("intro", "Every button here is a Java listener in ProductsView; "
                        + "the server keeps the state and sends only what changed."))
                .child(search)
                .child(table);
    }

    // ── the edit dialog ────────────────────────────────────────────────────

    private UiDialog editDialog(State s) {
        UiNode form = child("editor", s.editor, new ProductEditor(products).onFinished(() -> s.editor = null));
        UiDialog dialog = UiDialog.of(s.editor.isNewProduct() ? "New product" : "Edit product",
                context().instanceUrl(), form);
        dialog.setId("edit-dialog");
        return dialog;
    }

    // ── SSR / SPA switch ───────────────────────────────────────────────────

    /**
     * The demo runs SSR-first; a cookie switches it to the SPA. Switching to
     * SSR needs a real reload, which only the SPA can do — so that link is an
     * {@code INVOKE} of a client handler the bootstrap script registers.
     */
    private UiNode modeBar() {
        boolean spa = StatefulDemo.isSpa(context().request());
        UiStack bar = UiStack.of("mode-bar").direction(UiStack.Direction.HORIZONTAL).withCssClass("sui-toggle-row");
        bar.child(UiText.of("mode-label", "Mode: " + (spa ? "SPA (patches over fetch)" : "SSR (no JavaScript)")));
        if (spa) {
            bar.child(UiAction.link("to-ssr", "Switch to SSR").onClick(UiTrigger.invoke("switch-to-ssr")));
        } else {
            bar.child(UiLink.of("to-spa", "/mode?mode=spa", "Switch to SPA"));
        }
        bar.child(UiLink.of("to-counter", "/counter", "Counter demo →"));
        return bar;
    }
}
