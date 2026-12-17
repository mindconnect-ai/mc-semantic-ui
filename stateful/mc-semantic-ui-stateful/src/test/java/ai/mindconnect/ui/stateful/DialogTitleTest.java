package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiDialog;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A dialog's title made from the model it was opened with; its name comes from the component's class, never the title. */
class DialogTitleTest {

    public static class Product {
        public String id;
        public String name = "";
    }

    static final FormField<Product, String> NAME = FormField.text("name", "Name", (Product p) -> p.name,
            (p, v) -> p.name = v).required();
    static final FormBinding<Product> FORM = FormBinding.of(NAME);

    /** Apply saves and keeps the dialog open: a new product becomes one being edited. */
    public static class ProductEditComponent extends SuiComponent<Product> {
        @Override
        protected UiNode render(Product product) {
            return form(FORM, product).action(on(UiAction.primary("Apply")).click(e -> {
                if (FORM.writeBeanIfValid(e, product) && product.id == null) product.id = "p1";
            }));
        }
    }

    @SuiRoute("/products")
    public static class ProductsView extends SuiView<ProductsView.Model> {
        public static class Model {
            public int opens;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            var editor = new ProductEditComponent();
            UiDialog dialog = dialog(product -> product.id == null ? "New product" : "Edit product", editor);
            return UiStack.of(on(UiAction.primary("New")).click(e -> openDialog(editor, new Product())), dialog);
        }
    }

    private static Tab opened(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(ProductsView::new);
        var tab = new Tab(engine, "alice");
        tab.open("/products");
        return tab;
    }

    private static List<UiPatch.Operation> event(Tab tab, String node, Map<String, Object> payload) {
        var r = tab.event(node, "click", null, payload, SuiViewEngine.ToastDelivery.INLINE);
        return ((SuiViewEngine.PatchResponse) r).patch().getPatches();
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void theTitleFollowsTheModel_theNameTheComponentClass_andATitleChangeIsAMerge(StateLocation location) {
        var tab = opened(location);

        assertThat(event(tab, "new-action", Map.of())).singleElement().satisfies(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.APPEND);
            assertThat(op.getNode().getId()).isEqualTo("product-edit-dialog");
            assertThat(op.getNode().getTitle()).isEqualTo("New product");
            assertThat(op.getNode().toString()).contains("product-edit.apply-action");
        });

        var applied = event(tab, "product-edit.apply-action", Map.of("product-edit.name", "Lamp"));
        assertThat(applied).extracting(UiPatch.Operation::getOp).doesNotContain(UiPatch.Op.REPLACE, UiPatch.Op.APPEND);
        assertThat(applied).anySatisfy(op -> {
            assertThat(op.getOp()).isEqualTo(UiPatch.Op.MERGE);
            assertThat(op.getTargetId()).isEqualTo("product-edit-dialog");
            assertThat(op.getAttributes()).containsEntry("title", "Edit product");
        });
        assertThat(tab.reload().page().getDialogs()).singleElement()
                .satisfies(d -> assertThat(d.getTitle()).isEqualTo("Edit product"));
    }
}
