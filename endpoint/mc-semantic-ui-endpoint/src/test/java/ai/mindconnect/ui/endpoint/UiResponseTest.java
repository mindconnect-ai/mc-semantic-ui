package ai.mindconnect.ui.endpoint;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UiResponseTest {

    @Test
    void keepsHeadersAroundOneAnswerAndReplacesAHeaderOfTheSameName() {
        var answer = UiResponse.done().withHeader("ETag", "\"1\"").cacheFor(Duration.ofMinutes(5))
                .withHeader("etag", "\"2\"");
        var with = assertInstanceOf(UiResponse.WithHeaders.class, answer);
        assertInstanceOf(UiResponse.Done.class, with.response());
        assertEquals(Map.of("etag", "\"2\""), Map.copyOf(with.headers()));
        assertEquals("\"2\"", with.headers().get("ETAG"));
        assertEquals(new UiResponse.Caching(Duration.ofMinutes(5), false), with.caching());
        assertThrows(IllegalArgumentException.class, () -> UiResponse.done().cacheFor(Duration.ofSeconds(-1)));
    }

    @Test
    void keepsOneCookieOfEachNameAndSaysWhoMayCacheTheAnswer() {
        var answer = UiResponse.html("<p>no</p>").withCookie("relogin", "1", Duration.ofMinutes(10))
                .cacheForEveryone(Duration.ofDays(1))
                .withCookie(UiResponse.Cookie.of("theme", "dark").withHttpOnly(false))
                .withCookie("relogin", "2", Duration.ZERO);
        var with = assertInstanceOf(UiResponse.WithHeaders.class, answer);
        assertEquals(List.of("theme", "relogin"), with.cookies().stream().map(UiResponse.Cookie::name).toList());
        assertEquals("2", with.cookies().get(1).value());
        assertEquals(Duration.ZERO, with.cookies().get(1).maxAge());
        assertEquals(new UiResponse.Caching(Duration.ofDays(1), true), with.caching());
        assertEquals(new UiResponse.Text("<p>no</p>", "text/html"), with.response());
        assertThrows(IllegalArgumentException.class, () -> UiResponse.Cookie.of("a", "b").withMaxAge(Duration.ofSeconds(-1)));
    }

    @Test
    void aRefusalSaysWhyInPlainTextOrInADocumentOfItsOwn() {
        assertEquals(new UiResponse.Forbidden("<h1>No</h1>", "text/html"), UiResponse.forbidden("<h1>No</h1>", "text/html"));
        assertEquals(new UiResponse.Forbidden("no", null), UiResponse.forbidden("no"));
        assertEquals(new UiResponse.NotFound("<h1>Gone</h1>", "text/html"), UiResponse.notFound("<h1>Gone</h1>", "text/html"));
        assertEquals(new UiResponse.Failed(null, null), UiResponse.failed(null));
        assertEquals(new UiResponse.Unauthorized("<a>Sign in</a>", "text/html"),
                UiResponse.unauthorized("<a>Sign in</a>", "text/html"));
        assertEquals(new UiResponse.Unauthorized(null, null), UiResponse.unauthorized());
        assertEquals(new UiResponse.Invalid(null, null), UiResponse.invalid());
        assertEquals(new UiResponse.TooLarge("big", "text/html"), UiResponse.tooLarge("big", "text/html"));
        assertEquals(new UiResponse.Unavailable(null, null), UiResponse.unavailable());
        assertEquals(new UiResponse.Failed("x", "text/html"), UiResponse.failed("x", "text/html"));
    }

    @Test
    void aSessionReadsAValueWithoutCreatingIt() {
        var session = UiSession.inMemory();
        assertEquals(null, session.<String>get("shown"));
        session.put("shown", "c1");
        assertEquals("c1", session.<String>get("shown"));
    }
}
