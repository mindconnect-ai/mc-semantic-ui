package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.stateful.SuiViewEngineTest.Tab;
import ai.mindconnect.ui.stateful.SuiViewSettings.StateLocation;
import ai.mindconnect.ui.stateful.store.InMemoryViewStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** One Save on the parent that submits the forms of nested children: {@code e.child(name)}. */
class ParentReadsChildFormTest {

    record Address(String street, String city) { }

    static final FormField<Address, String> STREET = FormField.text("street", "Street", Address::street).required();
    static final FormField<Address, String> CITY = FormField.text("city", "City", Address::city).required();
    static final FormBinding<Address> ADDRESS_FORM = FormBinding.ofRecord(Address.class, STREET, CITY);

    /** A form and nothing else: no button of its own. */
    public static class AddressForm extends SuiComponent<AddressForm.Model> {
        public static class Model {
            public Address address = new Address(null, null);
        }

        @Override
        protected UiNode render(Model model) {
            return form(ADDRESS_FORM, model.address);
        }
    }

    /** An address a level deeper: a component that mounts a component. */
    public static class Shipping extends SuiComponent<Shipping.Model> {
        public static class Model {
            public AddressForm.Model address = new AddressForm.Model();
        }

        private final AddressForm addressForm = new AddressForm();

        @Override
        protected UiNode render(Model model) {
            return addressForm.of(model.address);
        }
    }

    @SuiRoute("/order")
    public static class OrderView extends SuiView<OrderView.Model> {
        public static class Model {
            public AddressForm.Model billing = new AddressForm.Model();
            public Shipping.Model shipping = new Shipping.Model();
        }

        final List<Address> saved;
        private final AddressForm addressForm = new AddressForm();
        private final Shipping shipping = new Shipping();

        OrderView(List<Address> saved) {
            this.saved = saved;
        }

        @Override
        protected Model initialModel(RouteParams params) {
            return new Model();
        }

        @Override
        protected UiNode render(Model model) {
            return UiStack.of("order")
                    .child(addressForm.of(model.billing))
                    .child(shipping.of(model.shipping))
                    .child(on(UiAction.primary("Save")).payload("order").click(e -> {
                        // A valid form shows its object again: what it read goes there, even while the other is invalid.
                        var billing = ADDRESS_FORM.writeRecordIfValid(e.child("billing"), null);
                        billing.ifPresent(address -> model.billing.address = address);
                        var shipped = ADDRESS_FORM.writeRecordIfValid(e.child("shipping").child("address"), null);
                        shipped.ifPresent(address -> model.shipping.address.address = address);
                        if (billing.isPresent() && shipped.isPresent()) {
                            saved.add(billing.get());
                            saved.add(shipped.get());
                        }
                    }));
        }
    }

    @SuiRoute("/stray")
    public static class StrayView extends SuiView<OrderView.Model> {
        private final AddressForm addressForm = new AddressForm();

        @Override
        protected OrderView.Model initialModel(RouteParams params) {
            return new OrderView.Model();
        }

        @Override
        protected UiNode render(OrderView.Model model) {
            // Reads the form without e.child(...): the view itself shows no address form.
            return UiStack.of(addressForm.of(model.billing),
                    on(UiAction.primary("Save")).click(e -> ADDRESS_FORM.submit(e)));
        }
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void idsChainThePrefixesOfNestedComponents(StateLocation location) {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> new OrderView(new ArrayList<>()));
        var page = new ObjectMapper().valueToTree(engine.open("/order", RouteParams.empty(), "alice", null).page());
        // The forms are the components' roots: they keep their own ids, the bean's place, prefixed.
        assertThat(page.findValuesAsText("id")).contains("billing.address", "billing.street",
                "shipping.address.address", "shipping.address.street", "shipping.address.city");
    }

    @org.junit.jupiter.api.Test
    void aFormReadFromTheWrongPartSaysHowToReachIt() {
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(StateLocation.SERVER));
        engine.register(StrayView::new);
        var tab = new Tab(engine, "alice");
        tab.open("/stray");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tab.event("save-action", "click", null, Map.of(),
                        SuiViewEngine.ToastDelivery.INLINE))
                .hasStackTraceContaining("e.child(name)");
    }

    @ParameterizedTest
    @EnumSource(StateLocation.class)
    void aParentSaveSubmitsItsChildrensForms(StateLocation location) {
        List<Address> saved = new ArrayList<>();
        var engine = new SuiViewEngine(new ObjectMapper().findAndRegisterModules(), new InMemoryViewStateStore(),
                SuiViewEngineTest.settings(location));
        engine.register(() -> new OrderView(saved));
        var tab = new Tab(engine, "alice");
        tab.open("/order");

        var invalid = ((SuiViewEngine.PatchResponse) tab.event("save-action", "click", null, Map.of(
                "billing.street", "Main St 1", "billing.city", "Bern",
                "shipping.address.street", "", "shipping.address.city", "Basel"), SuiViewEngine.ToastDelivery.INLINE))
                .patch().getPatches();
        assertThat(invalid).extracting(UiPatch.Operation::getTargetId).containsExactly("shipping.address.street");
        assertThat(saved).isEmpty();

        tab.event("save-action", "click", null, Map.of(
                "billing.street", "Main St 1", "billing.city", "Bern",
                "shipping.address.street", "Dock 4", "shipping.address.city", "Basel"), SuiViewEngine.ToastDelivery.INLINE);
        assertThat(saved).containsExactly(new Address("Main St 1", "Bern"), new Address("Dock 4", "Basel"));
    }
}
