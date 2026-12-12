package ai.mindconnect.ui.endpoint;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UiResponseTest {

    @Test
    void keepsHeadersAroundOneAnswerAndReplacesAHeaderOfTheSameName() {
        var answer = UiResponse.noContent().withHeader("ETag", "\"1\"").cacheFor(Duration.ofMinutes(5))
                .withHeader("etag", "\"2\"");
        var with = assertInstanceOf(UiResponse.WithHeaders.class, answer);
        assertInstanceOf(UiResponse.NoContent.class, with.response());
        assertEquals(Map.of("etag", "\"2\""), Map.copyOf(with.headers()));
        assertEquals("\"2\"", with.headers().get("ETAG"));
        assertEquals(Duration.ofMinutes(5), with.cacheFor());
        assertThrows(IllegalArgumentException.class, () -> UiResponse.noContent().cacheFor(Duration.ofSeconds(-1)));
    }

    @Test
    void letsAFilterChangeTheAnswerAndKeepTheHeaders() {
        UiResponse plain = UiResponse.text("a");
        assertSame(plain, plain.map(r -> r));
        var changed = assertInstanceOf(UiResponse.WithHeaders.class,
                plain.withHeader("X-A", "1").map(r -> UiResponse.text("b")));
        assertEquals("b", assertInstanceOf(UiResponse.Text.class, changed.response()).text());
        assertEquals("1", changed.headers().get("X-A"));
    }
}
