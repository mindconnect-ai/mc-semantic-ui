package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiLink;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.model.UiTrigger;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.TableBinding;
import ai.mindconnect.ui.stateful.TableColumn;
import ai.mindconnect.ui.stateful.TablePage;
import ai.mindconnect.ui.stateful.TableState;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Product admin: search, a sortable table that loads more rows on demand,
 * name, price and active edited in the row, a dialog for a new product or all
 * fields, delete with confirm. The model holds what the page shows; the
 * listeners change it and load what it shows next. Compare with the shop
 * demo's {@code ProductController} + four page classes.
 */
@SuiRoute("/products")
public class ProductsPage extends SuiView<ProductsPage.Model> {

    /** What a change to the products is published as. */
    static final String TOPIC = "products";

    /** Editing in a row needs the SPA: a row's cells cannot be one form without JavaScript. */
    static final TableBinding<Product> EDITABLE_TABLE = productTable(true);
    static final TableBinding<Product> READ_ONLY_TABLE = productTable(false);

    private static TableBinding<Product> productTable(boolean editable) {
        return TableBinding.of(product -> product.id().toString(),
                TableColumn.of("sku", "SKU", Product::sku).sortable(),
                (editable ? TableColumn.editable(ProductEditor.NAME) : TableColumn.of("name", "Name", Product::name)).sortable(),
                TableColumn.of("category", "Category", Product::category).sortable(),
                (editable ? TableColumn.editable(ProductEditor.PRICE) : TableColumn.of("price", "Price", Product::price)).sortable(),
                (editable ? TableColumn.editable(ProductEditor.ACTIVE) : TableColumn.of("active", "Active", Product::active))
                        .format(active -> active ? "yes" : "no"))
                .pageSize(8).loadMore();
    }

    public static class Model {
        String query = "";
        TableState table = new TableState();
        TablePage<Product> products;
        /** The product in the dialog; {@code null} = closed. */
        Product editing;
    }

    private final ProductRepository products;
    private final ProductEditor editor = new ProductEditor();

    public ProductsPage(ProductRepository products) {
        this.products = products;
        on(editor.saved, (model, product) -> {
            save(product.id() == null ? product.withId(UUID.randomUUID()) : product, product.id() == null);
            model.editing = null;
            reload(model);
        });
        on(editor.cancelled, (model, product) -> model.editing = null);
    }

    @Override
    protected Model initialModel(RouteParams params) {
        Model model = new Model();
        model.query = params.query("q", "");
        reload(model);
        return model;
    }

    @Override
    protected void refresh(Model model) {
        reload(model);
    }

    private void reload(Model model) {
        model.products = EDITABLE_TABLE.load(model.table, (offset, limit, sort) ->
                new TablePage<>(products.find(model.query, sort, offset, limit), products.count(model.query)));
    }

    @Override
    protected UiNode render(Model model) {
        title("Products · stateful demo");
        subscribe(TOPIC);
        boolean spa = StatefulDemo.isSpa(context().request());
        UiForm search = UiForm.of("search", null)
                .field(UiField.text("q", "Search", model.query).asEditable().placeholder("name, sku or category"))
                .action(on(UiAction.primary("Search")).click(e -> search(model, e.value("q", ""))))
                .action(on(UiAction.secondary("Clear")).click(e -> search(model, "")));

        return UiStack.of(
                modeBar(spa),
                UiText.of("Every button here is a Java listener in ProductsPage; "
                        + "the server keeps the model and sends only what changed."),
                search,
                table(spa ? EDITABLE_TABLE : READ_ONLY_TABLE, model.table, model.products, () -> reload(model),
                        (row, values) -> products.byId(UUID.fromString(row.id())).ifPresent(product ->
                                save(ProductEditor.PRODUCT_FORM.writeRecord(values, product), false)))
                        .title("Products (" + model.products.total() + ")")
                        .action(on(UiAction.primary("New product")).click(e -> model.editing =
                                new Product(null, "", "", ProductRepository.CATEGORIES.get(0), BigDecimal.ZERO, true)))
                        .rowAction(onRow(UiAction.secondary("All fields")).click(e ->
                                model.editing = products.byId(UUID.fromString(e.rowId())).orElse(null)))
                        .rowAction(onRow(UiAction.danger("Delete").confirm("Delete this product?")).click(e -> {
                            boolean gone = products.delete(UUID.fromString(e.rowId()));
                            toast(gone ? UiToast.success("Product deleted.") : UiToast.warn("Already gone."));
                            reload(model);
                        })),
                on(dialog(model.editing != null && model.editing.id() == null ? "New product" : "Edit product",
                        editor.of(model.editing))).close(e -> model.editing = null));
    }

    private void search(Model model, String query) {
        model.query = query;
        model.table.page(1).stopEditing();
        reload(model);
    }

    private void save(Product product, boolean isNew) {
        if (!isNew && products.byId(product.id()).isEmpty()) {
            toast(UiToast.warn("This product was deleted meanwhile."));
            return;
        }
        products.save(product);
        toast(UiToast.success(isNew ? "Product created." : "Product saved."));
    }

    /** SSR-first; a cookie switches to the SPA, and only the SPA can reload itself back to SSR. */
    private static UiNode modeBar(boolean spa) {
        return UiStack.of(
                UiText.of("Mode: " + (spa ? "SPA (patches over fetch)" : "SSR (no JavaScript)")),
                spa ? UiAction.link("to-ssr", "Switch to SSR").onClick(UiTrigger.invoke("switch-to-ssr"))
                        : UiLink.of("to-spa", "/mode?mode=spa", "Switch to SPA"),
                UiLink.of("to-counter", "/counter", "Counter demo →"),
                UiLink.of("to-supplier", "/supplier", "Supplier editor →"))
                .direction(UiStack.Direction.HORIZONTAL).withCssClass("sui-toggle-row");
    }
}
