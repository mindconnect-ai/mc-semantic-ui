package ai.mindconnect.ui.endpoint;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class UiRequestTooLargeTest {

    static final UiRoute UPLOAD = UiRoute.post("/upload").upload();
    static final UiRoute NOTE = UiRoute.post("/note");

    private final UiRouter router = new UiRouter()
            .handle(UPLOAD, r -> UiResponse.text(r.uploads().size() + " files"))
            .handle(NOTE, r -> UiResponse.text("q=" + r.query("q")));

    @Test
    void answersAnEndpointThatReadsWhatWasTooLargeAsTooLarge() throws Exception {
        var answer = router.dispatch(UiRequest.of(UPLOAD).tooLarge("Above 10 MB").build());
        assertEquals("Above 10 MB", assertInstanceOf(UiResponse.TooLarge.class, answer).message());
    }

    @Test
    void letsAnEndpointThatReadsNoBodyAnswerAndAMappingChooseTheAnswer() throws Exception {
        assertEquals("q=x", assertInstanceOf(UiResponse.Text.class,
                router.dispatch(UiRequest.of(NOTE).query("q", "x").tooLarge(null).build())).text());
        router.onError(UiRequest.TooLargeException.class, e -> UiResponse.text("toast: " + e.getMessage()));
        assertEquals("toast: Above 10 MB", assertInstanceOf(UiResponse.Text.class,
                router.dispatch(UiRequest.of(UPLOAD).tooLarge("Above 10 MB").build())).text());
    }
}
