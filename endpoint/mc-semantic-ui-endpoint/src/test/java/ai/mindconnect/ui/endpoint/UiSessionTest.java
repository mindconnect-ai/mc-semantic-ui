package ai.mindconnect.ui.endpoint;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class UiSessionTest {

    @Test
    void replacesAValueAndRemovesItWithNull() {
        UiSession session = UiSession.inMemory();
        session.put("last", "a");
        session.put("last", "b");
        assertEquals("b", session.get("last", () -> "made"));
        session.put("last", null);
        assertNull(session.get("last", () -> null));
    }
}
