package ai.mindconnect.ui.ext.mindmap;

import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.ssr.SuiServerRenderer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server templates and the browser painter draw the same map.
 *
 * <p>{@code map.expected.html} is the agreed markup for {@code map.json}. The
 * TypeScript test ({@code src/test/ts/mindmap.test.mjs}) holds the browser
 * renderer to it; this one holds the two Handlebars templates to the same
 * file, so the two cannot drift apart unnoticed. Whitespace between tags is
 * ignored, because each template ends in a newline.
 */
class MindmapSsrParityTest {

    private static String resource(String name) throws Exception {
        try (var in = Objects.requireNonNull(
                MindmapSsrParityTest.class.getResourceAsStream("/mindmap/" + name), name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String tidy(String html) {
        return html.replaceAll(">\\s+<", "><").trim();
    }

    private static String render(UiNode node) {
        return new SuiServerRenderer(new ObjectMapper().findAndRegisterModules()).render(node);
    }

    @Test
    void theTemplatesDrawMapJsonAsMapExpectedHtml() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        UiNode map = mapper.readValue(resource("map.json"), UiNode.class);

        String html = new SuiServerRenderer(mapper).render(map);

        assertEquals(tidy(resource("map.expected.html")), tidy(html));
    }

    @Test
    void theTemplatesDrawABalancedMapAsTheBrowserDoes() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        UiNode map = mapper.readValue(resource("balanced.json"), UiNode.class);

        String html = new SuiServerRenderer(mapper).render(map);

        assertEquals(tidy(resource("balanced.expected.html")), tidy(html));
    }

    @Test
    void aBalancedMapSharesTheChildrenOutToBothSides() {
        var map = UiMindmap.of("m", UiMindmapNode.of("root", "Root",
                UiMindmapNode.of("a", "A"), UiMindmapNode.of("b", "B").side(UiMindmapNode.Side.LEFT),
                UiMindmapNode.of("c", "C"), UiMindmapNode.of("d", "D"),
                UiMindmapNode.of("e", "E").side(UiMindmapNode.Side.RIGHT))).balanced();
        var center = map.getCenters().get(0);
        assertEquals(java.util.List.of("a", "c", "e"), center.right().stream().map(UiNode::getId).toList());
        assertEquals(java.util.List.of("b", "d"), center.left().stream().map(UiNode::getId).toList());
        String html = render(map);
        assertTrue(html.contains("class=\"sui-mindmap is-balanced\""), html);
        assertTrue(html.indexOf("is-left") < html.indexOf(">Root<"), html);
        assertTrue(html.indexOf(">Root<") < html.indexOf("id=\"a\""), html);
    }

    @Test
    void onlyColourSyntaxReachesTheStyleAttribute() {
        String html = render(UiMindmap.of("m", UiMindmapNode.of("a", "A",
                UiMindmapNode.of("b", "B").color("red;background:url(https://ev.il)"),
                UiMindmapNode.of("c", "C").color("#4f6bed")).color("expression(alert(1))")));
        assertTrue(!html.contains("ev.il") && !html.contains("expression"), html);
        assertTrue(html.contains("style=\"--sui-mindmap-accent:#4f6bed\""), html);
    }

    @Test
    void aNodeWithoutChildrenHasNothingToFold() {
        String html = render(UiMindmap.of("m", UiMindmapNode.of("a", "A").collapsed(true)));
        assertFalse(html.contains("sui-mindmap-toggle"), html);
        assertFalse(html.contains("aria-expanded"), html);
    }

    @Test
    void aFoldedBranchIsInThePageAndSaysHowMuchIsInIt() {
        String html = render(UiMindmap.of("m", UiMindmapNode.of("a", "A",
                UiMindmapNode.of("b", "B"), UiMindmapNode.of("c", "C")).collapsed(true)));
        assertTrue(html.contains("class=\"sui-mindmap-item is-collapsed\""), html);
        assertTrue(html.contains("aria-expanded=\"false\""), html);
        assertTrue(html.contains("aria-label=\"Expand\">2</button>"), html);
        assertTrue(html.contains("id=\"c\""), html);
    }

    @Test
    void aReadOnlyMapSaysSoAndALockedNodeIsNotDraggable() {
        String html = render(UiMindmap.of("m", UiMindmapNode.of("a", "A").locked(true), UiMindmapNode.of("b", "B"))
                .readOnly(true));
        assertTrue(html.contains("<sui-mindmap class=\"sui-mindmap\" id=\"m\" data-sui=\"mindmap\" data-readonly=\"\">"), html);
        assertEquals(1, html.split("draggable=\"true\"", -1).length - 1, html);
    }
}
