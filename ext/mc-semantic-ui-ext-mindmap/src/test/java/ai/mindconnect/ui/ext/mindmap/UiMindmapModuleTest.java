package ai.mindconnect.ui.ext.mindmap;

import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiTrigger;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mindmap nodes live here, not in the core — so they have to teach Jackson
 * about themselves. These tests prove the types are discoverable without any
 * manual wiring and round-trip inside an ordinary core tree, branches
 * included.
 */
class UiMindmapModuleTest {

    private static UiMindmap sample() {
        return UiMindmap.of("features",
                        UiMindmapNode.of("shop", "Shop",
                                UiMindmapNode.of("cart", "Cart").badge("3").tag("ui")
                                        .onClick(UiTrigger.go("/features/cart")),
                                UiMindmapNode.of("checkout", "Checkout",
                                        UiMindmapNode.of("pay", "Payment").locked(true)).collapsed(true)))
                .onMove(UiTrigger.api("POST", "/features/move?node={node}&to={to}&index={index}"))
                .onToggle(UiTrigger.api("POST", "/features/fold?node={node}&collapsed={collapsed}"));
    }

    @Test
    void serviceLoaderIsEnoughToRegisterTheSubtypes() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();

        String json = mapper.writeValueAsString(sample());
        assertTrue(json.contains("\"type\":\"mindmap\""), json);
        assertTrue(json.contains("\"type\":\"mindmap-node\""), json);

        UiNode back = mapper.readValue(json, UiNode.class);
        var map = assertInstanceOf(UiMindmap.class, back);
        assertEquals("features", map.getId());
        assertEquals("/features/move?node={node}&to={to}&index={index}", map.getOnMove().getUrl());
        assertEquals("/features/fold?node={node}&collapsed={collapsed}", map.getOnToggle().getUrl());
        var shop = map.getNodes().get(0);
        assertEquals(2, shop.getChildren().size());
        assertEquals("/features/cart", shop.getChildren().get(0).getOnClick().getUrl());
        var checkout = shop.getChildren().get(1);
        assertTrue(checkout.isCollapsed());
        assertTrue(checkout.getChildren().get(0).isLocked());
    }

    @Test
    void aMapNestsInsideAnOrdinaryCoreTree() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var stack = UiStack.of(sample());
        stack.setId("wrap");

        UiNode back = mapper.readValue(mapper.writeValueAsString(stack), UiNode.class);
        var children = ((UiStack) back).getChildren();
        assertEquals(1, children.size());
        assertInstanceOf(UiMindmap.class, children.get(0));
    }

    @Test
    void whatTheTemplatesAskOfANodeStaysOutOfTheJson() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var node = UiMindmapNode.of("a", "A", UiMindmapNode.of("b", "B")).color("#fff");
        assertTrue(node.isBranch());
        assertEquals(1, node.getChildCount());
        assertFalse(UiMindmapNode.of("x", "X").isBranch());
        String json = mapper.writeValueAsString(node);
        assertFalse(json.contains("branch") || json.contains("childCount") || json.contains("accentColor"), json);
        String map = mapper.writeValueAsString(UiMindmap.of("m", node).balanced());
        assertTrue(map.contains("\"layout\":\"BALANCED\""), map);
        assertFalse(map.contains("centers") || map.contains("balanced\""), map);
    }
}
