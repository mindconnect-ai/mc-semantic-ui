package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiField;
import ai.mindconnect.ui.model.UiForm;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.stateful.SuiComponent;
import ai.mindconnect.ui.stateful.UiEvent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The product form with validation, as a component: its state is a field of
 * the view's, its ids are namespaced, and it tells the view through callbacks
 * when it is done.
 */
public class ProductEditor extends SuiComponent<ProductEditor.State> {

    public static class State {
        /** Id of the product being edited; {@code "new"} for a fresh one. */
        String productId;
        /** Values typed into the form so a failed save does not wipe them. */
        Map<String, String> draft = new LinkedHashMap<>();
        /** Validation message; {@code null} = none. */
        String error;

        public static State forNewProduct() {
            State s = new State();
            s.productId = "new";
            s.draft.put("category", ProductRepository.CATEGORIES.get(0));
            s.draft.put("active", "true");
            return s;
        }

        public static State forProduct(Product p) {
            State s = new State();
            s.productId = p.id().toString();
            s.draft.put("sku", p.sku());
            s.draft.put("name", p.name());
            s.draft.put("category", p.category());
            s.draft.put("price", p.price());
            s.draft.put("active", Boolean.toString(p.active()));
            return s;
        }

        public boolean isNewProduct() {
            return "new".equals(productId);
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
        List<UiField.Option> categories = ProductRepository.CATEGORIES.stream()
                .map(c -> UiField.Option.of(c, c)).toList();
        UiForm form = UiForm.of(id("form"), null)
                .field(UiField.text(id("sku"), "SKU", s.draft.get("sku")).asEditable().asRequired())
                .field(UiField.text(id("name"), "Name", s.draft.get("name")).asEditable().asRequired())
                .field(UiField.select(id("category"), "Category", s.draft.get("category"), categories).asEditable())
                .field(UiField.number(id("price"), "Price", s.draft.get("price")).asEditable().step("0.01").min("0"))
                .field(UiField.bool(id("active"), "Active", Boolean.parseBoolean(s.draft.get("active"))).asEditable())
                .action(on(UiAction.primary(id("save"), s.isNewProduct() ? "Create" : "Save")).click(e -> save(s, e)))
                .action(on(UiAction.secondary(id("cancel"), "Cancel")).click(e -> finished.run()));
        if (s.error != null) form.error(s.error);
        return form;
    }

    private void save(State s, UiEvent e) {
        // Keep what was typed, whatever happens next.
        for (String key : List.of("sku", "name", "category", "price")) s.draft.put(key, e.value(key, ""));
        s.draft.put("active", Boolean.toString(e.boolValue("active")));

        String sku = e.value("sku", "").trim();
        String name = e.value("name", "").trim();
        if (sku.isEmpty() || name.isEmpty()) {
            s.error = "SKU and name are required.";
            return;
        }
        long cents;
        try {
            cents = Math.round(Double.parseDouble(e.value("price", "0").replace(',', '.')) * 100);
            if (cents < 0) throw new NumberFormatException();
        } catch (NumberFormatException ex) {
            s.error = "Price must be a number ≥ 0.";
            return;
        }
        String category = e.value("category", ProductRepository.CATEGORIES.get(0));
        boolean active = e.boolValue("active");

        if (s.isNewProduct()) {
            products.save(new Product(UUID.randomUUID(), sku, name, category, cents, active));
            toast(UiToast.success("Product created."));
        } else {
            products.byId(UUID.fromString(s.productId)).ifPresentOrElse(
                    p -> {
                        products.save(p.with(sku, name, category, cents, active));
                        toast(UiToast.success("Product saved."));
                    },
                    () -> toast(UiToast.warn("This product was deleted meanwhile.")));
        }
        finished.run();
    }
}
