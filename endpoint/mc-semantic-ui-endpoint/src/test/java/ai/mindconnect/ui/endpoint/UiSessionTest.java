package ai.mindconnect.ui.endpoint;

import org.junit.jupiter.api.Test;

import java.util.function.Supplier;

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

    @Test
    void anImplementationWithoutPutGetsOneFromGetAndRemove() {
        UiSession inner = UiSession.inMemory();
        UiSession plain = new UiSession() {
            @Override
            public <T> T get(String key, Supplier<T> create) {
                return inner.get(key, create);
            }

            @Override
            public void remove(String key) {
                inner.remove(key);
            }
        };
        plain.put("last", "a");
        plain.put("last", "b");
        assertEquals("b", plain.get("last", () -> "made"));
    }
}
