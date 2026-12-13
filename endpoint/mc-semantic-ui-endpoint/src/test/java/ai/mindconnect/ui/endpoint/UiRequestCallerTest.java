package ai.mindconnect.ui.endpoint;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a request says about the caller beyond what was sent: the host, the cookies, the kind of answer wanted. */
class UiRequestCallerTest {

    private static final UiRoute ROUTE = UiRoute.get("/agents");

    @Test
    void readsTheHostWithoutItsPort() {
        assertEquals("brand.example", UiRequest.of(ROUTE).host("brand.example:8443").build().host());
        assertEquals("brand.example", UiRequest.of(ROUTE).host("brand.example").build().host());
        assertEquals("[::1]", UiRequest.of(ROUTE).host("[::1]:8080").build().host());
        assertNull(UiRequest.of(ROUTE).build().host());
        assertNull(UiRequest.of(ROUTE).host(" ").build().host());
    }

    @Test
    void readsACookieByItsExactName() {
        var request = UiRequest.of(ROUTE).header("cookie", "a=1; relogin=\"yes\" ; b=x=y").cookie("c", "3").build();
        assertEquals("1", request.cookie("a"));
        assertEquals("yes", request.cookie("relogin"));
        assertEquals("x=y", request.cookie("b"));
        assertEquals("3", request.cookie("c"));
        assertNull(request.cookie("A"));
        assertNull(UiRequest.of(ROUTE).build().cookie("a"));
    }

    @Test
    void prefersHtmlWhenTheAcceptHeaderNamesItBeforeOrAboveJson() {
        assertTrue(accepts("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"));
        assertTrue(accepts("text/html, application/json"));
        assertTrue(accepts("application/json;q=0.5, text/html"));
        assertFalse(accepts("application/json"));
        assertFalse(accepts("application/json, text/html"));
        assertFalse(accepts("text/html;q=0.4, application/json;q=0.9"));
        assertFalse(accepts("text/html;q=0"));
        assertFalse(accepts("*/*"));
        assertFalse(accepts("text/event-stream"));
        assertFalse(UiRequest.of(ROUTE).build().prefersHtml());
    }

    private static boolean accepts(String accept) {
        return UiRequest.of(ROUTE).header("Accept", accept).build().prefersHtml();
    }
}
