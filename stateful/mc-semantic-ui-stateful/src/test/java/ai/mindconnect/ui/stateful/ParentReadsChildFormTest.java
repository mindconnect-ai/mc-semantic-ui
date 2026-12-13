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
    static final FormBinding<Address> ADDRESS_FORM = FormBinding.of(STREET, CITY);

    /** A form and nothing else: no button of its own. */
    public static class AddressForm extends SuiComponent<AddressForm.State> {
        public static class State {
            public FormState form = ADDRESS_FORM.stateOf(null);
        }

        @Override
        protected UiNode render(State s) {
            return form("form", ADDRESS_FORM, s.form);
        }
    }

    /** Two addresses, the second one a level deeper. */
    public static class Shipping extends SuiComponent<Shipping.State> {
        public static class State {
            public AddressForm.State address = new AddressForm.State();
        }

        @Override
        protected UiNode render(State s) {
            return child("address", s.address, new AddressForm());
        }
    }

    @SuiRoute("/order")
    public static class OrderView extends SuiView<OrderView.State> {
        public static class State {
            public AddressForm.State billing = new AddressForm.State();
            public Shipping.State shipping = new Shipping.State();
        }

        final List<Address> saved;

        OrderView(List<Address> saved) {
            this.saved = saved;
        }

        @Override
        protected State initialState(RouteParams params) {
            return new State();
        }

        @Override
        protected UiNode render(State s) {
            return UiStack.of("order")
                    .child(child("billing", s.billing, new AddressForm()))
                    .child(child("shipping", s.shipping, new Shipping()))
                    .child(on(UiAction.primary("save", "Save")).payload("order").click(e -> {
                        var billing = ADDRESS_FORM.submit(e.child("billing"), s.billing.form);
                        var shipping = ADDRESS_FORM.submit(e.child("shipping").child("address"), s.shipping.address.form);
                        if (billing.isPresent() && shipping.isPresent()) {
                            saved.add(new Address(billing.get().get(STREET), billing.get().get(CITY)));
                            saved.add(new Address(shipping.get().get(STREET), shipping.get().get(CITY)));
                        }
                    }));
        }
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

        var invalid = ((SuiViewEngine.PatchResponse) tab.event("save", "click", null, Map.of(
                "billing.street", "Main St 1", "billing.city", "Bern",
                "shipping.address.street", "", "shipping.address.city", "Basel"), SuiViewEngine.ToastDelivery.INLINE))
                .patch().getPatches();
        assertThat(invalid).extracting(UiPatch.Operation::getTargetId).containsExactly("shipping.address.street");
        assertThat(saved).isEmpty();

        tab.event("save", "click", null, Map.of(
                "billing.street", "Main St 1", "billing.city", "Bern",
                "shipping.address.street", "Dock 4", "shipping.address.city", "Basel"), SuiViewEngine.ToastDelivery.INLINE);
        assertThat(saved).containsExactly(new Address("Main St 1", "Bern"), new Address("Dock 4", "Basel"));
    }
}
