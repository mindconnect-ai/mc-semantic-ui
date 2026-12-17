package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.stateful.store.ViewInstance;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Where view instances live between two calls — the one thing that differs
 * between keeping the state on the server ({@link ServerViewStateHolder},
 * a {@link ai.mindconnect.ui.stateful.store.ViewStateStore} and an id in the
 * address) and handing it to the client ({@link ClientViewStateHolder}, a
 * signed packet in a header). The engine does the same work with either.
 */
interface ViewStateHolder {

    /** A new instance of the view at {@code route} for {@code owner}, not kept yet. */
    ViewInstance create(String route, Class<?> viewClass, String owner, RouteParams params);

    /** The address the client shows for the instance: {@code UiPage.navigate}, {@link ViewContext#instanceUrl()}. */
    String address(ViewInstance instance);

    /** Keeps a just created instance. */
    void keepNew(ViewInstance instance);

    /**
     * Keeps a changed instance, whose version was {@code expectedVersion}
     * when it was loaded.
     *
     * @throws ai.mindconnect.ui.stateful.store.VersionConflictException somebody changed it meanwhile
     */
    void keep(ViewInstance instance, long expectedVersion);

    /** What names an instance in a page's address, or {@code null}. */
    String referenceInAddress(UiRequest request);

    /** What names the instance an event is for, or {@code null}. */
    String referenceInEvent(UiRequest request);

    /**
     * The instance {@code reference} names, when it belongs to {@code owner}.
     *
     * @throws StatefulException.UnknownInstance unknown, expired, somebody else's or not to be trusted
     */
    ViewInstance load(String reference, String owner);

    /**
     * The page the client is showing for a loaded instance, or {@code null}
     * when that is not known — the answer is then the whole page.
     * {@code pageOfLoadedState} renders the loaded state, which is the page
     * the client got unless the data behind the view moved on.
     */
    JsonNode pageShown(ViewInstance instance, Supplier<JsonNode> pageOfLoadedState);

    /** Headers every answer about the instance carries. */
    Map<String, String> answerHeaders(ViewInstance instance);

    /** Headers a page asks the client to send back with its triggers ({@code UiPage.requestHeaders}). */
    Map<String, String> requestHeaders(ViewInstance instance);

    /** The address of the instance {@code reference} names, for anybody, or {@code null}. */
    String addressOf(String reference);

    /** Drops instances not touched since {@code idleBefore}; returns how many. */
    int expireIdle(Instant idleBefore);

    void discard(String reference);

    // ── push ───────────────────────────────────────────────────────────────

    /** The page a push stream is for: its id, the instance id its event URLs carry, the topics its render declares. */
    record PushPage(String pageId, String instanceId, Set<String> topics) {
    }

    /** Names the page an instance shows, the same on every call about it — what its push connection is known by. */
    String pageId(ViewInstance instance);

    /** Where the page opens its push stream while its render declares {@code topics}. */
    String pushAddress(ViewInstance instance, Set<String> topics);

    /**
     * The page a push stream request is for, when it belongs to {@code owner},
     * with the topics its render declares; {@code topicsOfRender} renders a
     * loaded instance and says which.
     *
     * @throws StatefulException.UnknownInstance unknown, expired, somebody else's or not to be trusted
     */
    PushPage pushPage(UiRequest request, String owner, Function<ViewInstance, Set<String>> topicsOfRender);
}
