package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiLink;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.model.UiTrigger;
import ai.mindconnect.ui.stateful.BoundTable;
import ai.mindconnect.ui.stateful.FormValues;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.TableBinding;
import ai.mindconnect.ui.stateful.TableColumn;
import ai.mindconnect.ui.stateful.TableDataSource;
import ai.mindconnect.ui.stateful.TableState;

import java.util.UUID;

/**
 * Product admin: search, a sortable table that loads more rows on demand,
 * name, price and active edited in the row, a dialog for a new product or all
 * fields, delete with confirm — one view class with the listeners next to the
 * nodes they belong to, the table declared once as a {@link TableBinding},
 * the dialog's form a {@link ProductEditor} component. Compare with the shop
 * demo's {@code ProductController} + four page classes doing the same with
 * one endpoint per action.
 */
@SuiRoute("/products")
public class ProductsView extends SuiView<ProductsView.State> {

    /** What a change to the products is published as. */
    static final String TOPIC = "products";

    /** Editing in a row needs the SPA: a row's cells cannot be one form without JavaScript. */
    static final TableBinding<Product> EDITABLE_TABLE = productTable(true);
    static final TableBinding<Product> READ_ONLY_TABLE = productTable(false);

    private static TableBinding<Product> productTable(boolean editable) {
        return TableBinding.of(p -> p.id().toString(),
                TableColumn.of("sku", "SKU", Product::sku).sortable(),
                (editable ? TableColumn.editable(ProductEditor.NAME) : TableColumn.of("name", "Name", Product::name)).sortable(),
                TableColumn.of("category", "Category", Product::category).sortable(),
                (editable ? TableColumn.editable(ProductEditor.PRICE) : TableColumn.of("price", "Price", Product::price)).sortable(),
                (editable ? TableColumn.editable(ProductEditor.ACTIVE) : TableColumn.of("active", "Active", Product::active))
                        .format(active -> active ? "yes" : "no"))
                .pageSize(8).loadMore();
    }

    /** Everything that lives between requests. Plain JSON — never the rows. */
    public static class State {
        String query = "";
        TableState table = new TableState();
        /** The dialog's form; {@code null} = closed. */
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
        return s;
    }

    @Override
    protected UiNode render(State s) {
        title("Products · stateful demo");
        // Another tab saves a product: this page fetches itself again.
        subscribe(TOPIC);
        if (s.editor != null) dialog(editDialog(s));

        UiForm search = UiForm.of("search", null)
                .field(UiField.text("q", "Search", s.query).asEditable().placeholder("name, sku or category"))
                .action(on(UiAction.primary("do-search", "Search")).click(e -> search(s, e.value("q", ""))))
                .action(on(UiAction.secondary("clear", "Clear")).click(e -> search(s, "")));

        TableDataSource<Product> source = (offset, limit, sort) ->
                new TableDataSource.Page<>(products.find(s.query, sort, offset, limit), products.count(s.query));
        BoundTable bound = table("products", StatefulDemo.isSpa(context().request()) ? EDITABLE_TABLE : READ_ONLY_TABLE,
                s.table, source).onRowSave((rowId, values) -> saveRow(rowId, values));
        bound.table().setTitle("Products (" + bound.total() + ")");
        bound.table()
                .action(on(UiAction.primary("new", "New product")).click(e -> s.editor = ProductEditor.State.forNewProduct()))
                .rowAction(onRow(UiAction.secondary("details", "All fields")).click(e ->
                        products.byId(UUID.fromString(e.rowId())).ifPresent(p -> s.editor = ProductEditor.State.forProduct(p))))
                .rowAction(onRow(UiAction.danger("delete", "Delete").confirm("Delete this product?")).click(e -> {
                    boolean gone = products.delete(UUID.fromString(e.rowId()));
                    toast(gone ? UiToast.success("Product deleted.") : UiToast.warn("Already gone."));
                }));

        return UiStack.of("products-page")
                .child(modeBar())
                .child(UiText.of("intro", "Every button here is a Java listener in ProductsView; "
                        + "the server keeps the state and sends only what changed."))
                .child(search)
                .child(bound.node());
    }

    private static void search(State s, String query) {
        s.query = query;
        s.table.page(1).stopEditing();
    }

    private void saveRow(String rowId, FormValues v) {
        products.byId(UUID.fromString(rowId)).ifPresentOrElse(p -> {
            products.save(p.with(p.sku(), v.get(ProductEditor.NAME), p.category(), ProductEditor.cents(v.get(ProductEditor.PRICE)),
                    v.get(ProductEditor.ACTIVE)));
            toast(UiToast.success("Product saved."));
        }, () -> toast(UiToast.warn("This product was deleted meanwhile.")));
    }

    // ── the edit dialog ────────────────────────────────────────────────────

    private UiDialog editDialog(State s) {
        UiNode form = child("editor", s.editor, new ProductEditor(products).onFinished(() -> s.editor = null));
        // The × (backdrop, Escape) is an event like any other: the state closes the dialog.
        return on(UiDialog.withId("edit-dialog", s.editor.isNewProduct() ? "New product" : "Edit product", form))
                .close(e -> s.editor = null);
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
        bar.child(UiLink.of("to-supplier", "/supplier", "Supplier editor →"));
        return bar;
    }
}
