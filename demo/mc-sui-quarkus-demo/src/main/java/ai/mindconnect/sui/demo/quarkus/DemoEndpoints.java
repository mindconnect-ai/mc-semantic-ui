package ai.mindconnect.sui.demo.quarkus;

import ai.mindconnect.ui.endpoint.UiEndpoint;
import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.endpoint.UiGet;
import ai.mindconnect.ui.endpoint.UiPost;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiSession;
import ai.mindconnect.ui.endpoint.UiUploadedFile;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.model.UiToast;
import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * The demo's endpoints, written against Semantic UI's endpoint framework and
 * not against Quarkus REST: Quarkus only finds this class as a bean; the
 * endpoint adapter mounts the routes. Nothing injects the bean, so it is
 * marked unremovable: Quarkus would drop it from the application otherwise.
 *
 * <p>The annotation processor writes {@code DemoRoutes} from this class.
 * {@link DemoPage} builds its buttons from that, so a button's trigger and the
 * method it calls come from the same declaration.
 */
@ApplicationScoped
@Unremovable
@UiEndpoint
public class DemoEndpoints {

    /** What the upload's option form sends along with the file. */
    public record AttachOptions(boolean shout, String note) {
    }

    @UiGet
    UiPage home(UiSession session) {
        return DemoPage.of(counter(session).get());
    }

    @UiPost("/count")
    UiPatch count(UiSession session) {
        int now = counter(session).incrementAndGet();
        return UiPatch.of()
                .patch(UiPatch.Operation.replace("count", DemoPage.count(now)))
                .toast(UiToast.success("Counted."));
    }

    @UiPost(value = "/tick", stream = true)
    UiResponse tick() {
        return UiResponse.stream("ticks", "Ticks", DemoRoutes.HOME.url(), DemoEndpoints::tick);
    }

    /** The file's name and size, with the two values the option form sent beside it. */
    @UiPost("/attach")
    UiPatch attach(UiUploadedFile file, AttachOptions options) {
        String said = file.name() + ", " + file.size() + " bytes"
                + (options.note() == null ? "" : " — " + options.note());
        return UiPatch.of()
                .patch(UiPatch.Operation.replace("attached",
                        UiText.of("attached", options.shout() ? said.toUpperCase() : said)))
                .toast(UiToast.success("Uploaded."));
    }

    private static AtomicInteger counter(UiSession session) {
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
}
