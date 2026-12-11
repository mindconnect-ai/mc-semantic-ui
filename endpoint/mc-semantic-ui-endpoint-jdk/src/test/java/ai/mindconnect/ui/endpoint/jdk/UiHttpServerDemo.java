package ai.mindconnect.ui.endpoint.jdk;

import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import ai.mindconnect.ui.endpoint.UiRouter;
import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.ssr.SuiHtmlDocument;
import ai.mindconnect.ui.ssr.SuiServerRenderer;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * A whole Semantic UI application with no web framework: one page, a button
 * that patches it, a button that starts a stream. Run {@code main} and open
 * <a href="http://localhost:9094">localhost:9094</a>.
 *
 * <p>The page is rendered on the server first and then taken over by the SPA
 * bootstrap in {@code static/spa/bootstrap.js}, so the buttons work through
 * the event bus: JSON for the patch, server-sent events for the stream.
 */
public final class UiHttpServerDemo implements UiEndpoints {

    static final UiRoute HOME  = UiRoute.get("/");
    static final UiRoute COUNT = UiRoute.post("/count");
    static final UiRoute TICK  = UiRoute.post("/tick").streaming();

    @Override
    public void register(UiRouter router) {
        router.handle(HOME, request -> UiResponse.page(page(counter(request.session()).get())));
        router.handle(COUNT, request -> {
            int now = counter(request.session()).incrementAndGet();
            return UiResponse.patch(UiPatch.of()
                    .patch(UiPatch.Operation.replace("count", UiText.of("count", "Clicked " + now + " time(s)")))
                    .toast(UiToast.success("Counted.")));
        });
        router.handle(TICK, request -> UiResponse.stream("ticks", "Ticks", HOME.url(), UiHttpServerDemo::tick));
    }

    private static AtomicInteger counter(ai.mindconnect.ui.endpoint.UiSession session) {
        return session.get("counter", AtomicInteger::new);
    }

    /** Five ticks, one a second, each a patch the bus applies; then the stream ends. */
    private static void tick(UiEventSink sink) {
        Thread.ofVirtual().start(() -> {
            try {
                for (int i = 1; i <= 5; i++) {
                    sink.patch(UiPatch.of().patch(
                            UiPatch.Operation.replace("ticks", UiText.of("ticks", "Tick " + i + " of 5"))));
                    Thread.sleep(1000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                sink.close();
            }
        });
    }

    private static UiPage page(int count) {
        return UiPage.show(UiStack.of(
                UiText.of("title", "Semantic UI on the JDK server"),
                UiText.of("count", "Clicked " + count + " time(s)"),
                UiAction.primary("count-button", "Count").onClick(COUNT.trigger()),
                UiText.of("ticks", "No stream yet"),
                UiAction.secondary("tick-button", "Start stream").onClick(TICK.trigger())));
    }

    public static void main(String[] args) throws Exception {
        var document = new SuiHtmlDocument(new SuiServerRenderer());
        var options = new SuiHtmlDocument.Options(null, "/spa/bootstrap.js", null);
        var router = new UiRouter().add(new UiHttpServerDemo());

        try (var server = UiHttpServer.on(router).port(9094).html(page -> document.render(page, options)).start()) {
            System.out.println("http://localhost:" + server.port());
            Thread.currentThread().join();
        }
    }
}
