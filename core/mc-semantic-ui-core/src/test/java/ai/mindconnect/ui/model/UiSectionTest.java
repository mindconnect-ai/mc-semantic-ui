package ai.mindconnect.ui.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Sections added ready-made, in one chain with the ones built in place. */
class UiSectionTest {

    @Test
    void aReadyMadeEntryJoinsTheChainInOrder() {
        UiSectionEntry orders = UiSectionEntry.of("orders", "Orders", UiText.of("o", "orders"));
        orders.setOnClick(UiTrigger.api("POST", "/sui/s/1/orders/click"));

        UiSection tabs = UiSection.of("tabs", null)
                .section("profile", "Profile", UiText.of("p", "profile"))
                .section(orders);

        assertEquals(2, tabs.getSections().size());
        assertSame(orders, tabs.getSections().get(1));
        assertEquals("/sui/s/1/orders/click", tabs.getSections().get(1).getOnClick().getUrl());
    }
}
