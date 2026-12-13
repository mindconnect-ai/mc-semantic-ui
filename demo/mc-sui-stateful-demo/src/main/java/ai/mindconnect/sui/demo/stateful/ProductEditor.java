package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.FormState;
import ai.mindconnect.ui.stateful.FormValues;
import ai.mindconnect.ui.stateful.SuiComponent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * The product form with validation, as a component: its state is a field of
 * the view's, its ids are namespaced, and it tells the view through callbacks
 * when it is done. The fields, their rules and how they read a product are
 * declared once in {@link #PRODUCT_FORM}.
 */
public class ProductEditor extends SuiComponent<ProductEditor.State> {

    static final FormField<Product, String> SKU = FormField.text("sku", "SKU", Product::sku).required();
    static final FormField<Product, String> NAME = FormField.text("name", "Name", Product::name).required();
    static final FormField<Product, String> CATEGORY = FormField.select("category", "Category", Product::category,
            ProductRepository.CATEGORIES.stream().map(c -> UiField.Option.of(c, c)).toList());
    static final FormField<Product, BigDecimal> PRICE = FormField.decimal("price", "Price", Product::price)
            .required().min(BigDecimal.ZERO, "Price must be ≥ 0.").customize(field -> field.step("0.01"));
    static final FormField<Product, Boolean> ACTIVE = FormField.bool("active", "Active", Product::active);
    static final FormBinding<Product> PRODUCT_FORM = FormBinding.of(SKU, NAME, CATEGORY, PRICE, ACTIVE);

    public static class State {
        /** Id of the product being edited; {@code null} for a new one. */
        UUID productId;
        FormState form;

        public static State forNewProduct() {
            State s = new State();
            s.form = PRODUCT_FORM.stateOf(new Product(null, "", "", ProductRepository.CATEGORIES.get(0), 0, true));
            return s;
        }

        public static State forProduct(Product p) {
            State s = new State();
            s.productId = p.id();
            s.form = PRODUCT_FORM.stateOf(p);
            return s;
        }

        public boolean isNewProduct() {
            return productId == null;
        }
    }

    private final ProductRepository products;
    private Runnable finished = () -> { };

    public ProductEditor(ProductRepository products) {
        this.products = products;
    }

    /** Called when the product was saved or the editing cancelled. */
    public ProductEditor onFinished(Runnable listener) {
        this.finished = listener;
        return this;
    }

    @Override
    protected UiNode render(State s) {
        return form("form", PRODUCT_FORM, s.form)
                .action(on(UiAction.primary(id("save"), s.isNewProduct() ? "Create" : "Save"))
                        .click(e -> PRODUCT_FORM.submit(e, s.form).ifPresent(values -> save(s, values))))
                .action(on(UiAction.secondary(id("cancel"), "Cancel")).click(e -> finished.run()));
    }

    static long cents(BigDecimal price) {
        return price.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    private void save(State s, FormValues v) {
        long cents = cents(v.get(PRICE));
        if (s.isNewProduct()) {
            products.save(new Product(UUID.randomUUID(), v.get(SKU), v.get(NAME), v.get(CATEGORY), cents, v.get(ACTIVE)));
            toast(UiToast.success("Product created."));
        } else {
            products.byId(s.productId).ifPresentOrElse(
                    p -> {
                        products.save(p.with(v.get(SKU), v.get(NAME), v.get(CATEGORY), cents, v.get(ACTIVE)));
                        toast(UiToast.success("Product saved."));
                    },
                    () -> toast(UiToast.warn("This product was deleted meanwhile.")));
        }
        finished.run();
    }
}
