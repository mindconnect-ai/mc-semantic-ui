package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.stateful.Event;
import ai.mindconnect.ui.stateful.FormBinding;
import ai.mindconnect.ui.stateful.FormField;
import ai.mindconnect.ui.stateful.SuiComponent;

import java.math.BigDecimal;

/**
 * The product form with validation, as a component: it shows the product
 * the page is editing and tells the page when it was saved or cancelled. The
 * fields, their rules and how they read a product are declared once in
 * {@link #PRODUCT_FORM}; the table edits its rows with the same fields.
 */
public class ProductEditComponent extends SuiComponent<Product> {

    static final FormField<Product, String> SKU = FormField.text("sku", "SKU", Product::sku).required();
    static final FormField<Product, String> NAME = FormField.text("name", "Name", Product::name).required();
    static final FormField<Product, String> CATEGORY = FormField.select("category", "Category", Product::category,
            ProductRepository.CATEGORIES.stream().map(c -> UiField.Option.of(c, c)).toList());
    static final FormField<Product, BigDecimal> PRICE = FormField.decimal("price", "Price", Product::price)
            .required().min(BigDecimal.ZERO, "Price must be ≥ 0.").customize(field -> field.step("0.01"));
    static final FormField<Product, Boolean> ACTIVE = FormField.bool("active", "Active", Product::active);
    static final FormBinding<Product> PRODUCT_FORM = FormBinding.ofRecord(Product.class, SKU, NAME, CATEGORY, PRICE, ACTIVE);

    final Event<Product> saved = event();
    final Event<Product> cancelled = event();

    @Override
    protected UiNode render(Product product) {
        return form(PRODUCT_FORM, product)
                .action(on(UiAction.primary(product.id() == null ? "Create" : "Save")).click(e ->
                        PRODUCT_FORM.writeRecordIfValid(e, product).ifPresent(saved::fire)))
                .action(on(UiAction.secondary("Cancel")).click(e -> cancelled.fire(product)));
    }
}
