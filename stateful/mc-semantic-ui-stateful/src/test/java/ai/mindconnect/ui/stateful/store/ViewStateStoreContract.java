package ai.mindconnect.ui.stateful.store;

import ai.mindconnect.ui.model.UiAction;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;
import ai.mindconnect.ui.stateful.SuiViewEngine;
import ai.mindconnect.ui.stateful.SuiViewSettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * What every {@link ViewStateStore} promises, run against each implementation
 * by a subclass that says how to make one on empty storage.
 */
public abstract class ViewStateStoreContract {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    protected static final Instant T0 = Instant.parse("2026-03-01T10:00:00.123Z");

    protected ViewStateStore store;

    /** A store on empty storage. */
    protected abstract ViewStateStore newStore();

    /** A second store on the storage of the last {@link #newStore()}, as after a restart; {@code null} when nothing survives one. */
    protected ViewStateStore reopenedStore() {
        return null;
    }

    @BeforeEach
    void makeStore() {
        store = newStore();
    }

    protected static ViewInstance instance(String id, String owner, Instant touchedAt) {
        var v = new ViewInstance();
        v.setId(id);
        v.setRoute("/counter");
        v.setViewClass("com.example.CounterView");
        v.setOwner(owner);
        v.setVersion(1);
        v.setStateJson("{\"count\":1,\"note\":\"grüße \\\"quoted\\\" \\n\"}");
        v.setPageJson("{\"node\":{\"type\":\"text\",\"id\":\"t\",\"text\":\"" + "x".repeat(200_000) + "\"}}");
        v.setPendingToastsJson("[{\"message\":\"saved\"}]");
        v.setCreatedAt(T0.minusSeconds(60));
        v.setTouchedAt(touchedAt);
        return v;
    }

    protected static ViewInstance instance(String id) {
        return instance(id, "alice", T0);
    }

    // ── insert / load ──────────────────────────────────────────────────────

    @Test
    void anInsertedInstanceLoadsWithEveryField() {
        ViewInstance stored = instance("id-1");
        store.insert(stored);
        assertThat(store.load("id-1")).contains(stored);
    }

    @Test
    void nullableFieldsStayNull() {
        ViewInstance stored = instance("id-1");
        stored.setPageJson(null);
        stored.setPendingToastsJson(null);
        store.insert(stored);
        assertThat(store.load("id-1")).contains(stored);
    }

    @Test
    void anUnknownIdLoadsNothing() {
        assertThat(store.load("nobody")).isEmpty();
    }

    @Test
    void whatLoadReturnsIsACopy() {
        ViewInstance original = instance("id-1");
        store.insert(original);
        original.setStateJson("{\"changed\":true}");
        store.load("id-1").orElseThrow().setStateJson("{\"changed\":true}");
        assertThat(store.load("id-1").orElseThrow().getStateJson()).isEqualTo(instance("id-1").getStateJson());
    }

    @Test
    void anIdIsInsertedOnce() {
        store.insert(instance("id-1"));
        assertThatThrownBy(() -> store.insert(instance("id-1"))).isInstanceOf(IllegalStateException.class);
    }

    // ── update ─────────────────────────────────────────────────────────────

    @Test
    void anUpdateWithTheExpectedVersionReplacesTheInstance() {
        store.insert(instance("id-1"));
        ViewInstance next = instance("id-1");
        next.setVersion(2);
        next.setStateJson("{\"count\":2}");
        next.setPageJson("{\"node\":null}");
        next.setPendingToastsJson(null);
        next.setTouchedAt(T0.plusSeconds(5));
        store.update(next, 1);
        assertThat(store.load("id-1")).contains(next);
    }

    @Test
    void anUpdateWithAnotherVersionConflictsAndChangesNothing() {
        store.insert(instance("id-1"));
        ViewInstance next = instance("id-1");
        next.setVersion(3);
        next.setStateJson("{\"count\":3}");
        assertThatThrownBy(() -> store.update(next, 2)).isInstanceOf(VersionConflictException.class);
        assertThatThrownBy(() -> store.update(next, 0)).isInstanceOf(VersionConflictException.class);
        assertThat(store.load("id-1")).contains(instance("id-1"));
    }

    @Test
    void anUpdateOfAnUnknownIdConflictsAndCreatesNothing() {
        for (long expected : new long[]{1, 0, -1}) {
            assertThatThrownBy(() -> store.update(instance("ghost"), expected))
                    .as("expected version %d", expected)
                    .isInstanceOf(VersionConflictException.class);
        }
        assertThat(store.load("ghost")).isEmpty();
    }

    @Test
    void ofConcurrentUpdatesFromOneVersionExactlyOneWins() throws Exception {
        store.insert(instance("id-1"));
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (long version = 1; version <= 10; version++) {
                long expected = version;
                var start = new CountDownLatch(1);
                List<Future<Boolean>> attempts = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    int thread = t;
                    Callable<Boolean> attempt = () -> {
                        ViewInstance next = instance("id-1");
                        next.setVersion(expected + 1);
                        next.setStateJson("{\"winner\":" + thread + "}");
                        start.await();
                        try {
                            store.update(next, expected);
                            return true;
                        } catch (VersionConflictException lost) {
                            return false;
                        }
                    };
                    attempts.add(pool.submit(attempt));
                }
                start.countDown();
                int winners = 0;
                for (Future<Boolean> attempt : attempts) if (attempt.get()) winners++;
                assertThat(winners).as("winners from version %d", expected).isEqualTo(1);
                ViewInstance now = store.load("id-1").orElseThrow();
                assertThat(now.getVersion()).isEqualTo(expected + 1);
                assertThat(now.getStateJson()).startsWith("{\"winner\":");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ── touch / delete ─────────────────────────────────────────────────────

    @Test
    void touchMovesTouchedAtAndNothingElse() {
        store.insert(instance("id-1"));
        store.touch("id-1", T0.plusSeconds(90));
        ViewInstance expected = instance("id-1");
        expected.setTouchedAt(T0.plusSeconds(90));
        assertThat(store.load("id-1")).contains(expected);
    }

    @Test
    void touchingAnUnknownIdCreatesNothing() {
        store.touch("ghost", T0);
        assertThat(store.load("ghost")).isEmpty();
    }

    @Test
    void deleteRemovesTheInstanceAndIgnoresUnknownIds() {
        store.insert(instance("id-1"));
        store.insert(instance("id-2"));
        store.delete("id-1");
        store.delete("ghost");
        assertThat(store.load("id-1")).isEmpty();
        assertThat(store.load("id-2")).isPresent();
    }

    // ── expireIdle ─────────────────────────────────────────────────────────

    @Test
    void expireIdleRemovesWhatWasTouchedStrictlyBeforeTheCut() {
        store.insert(instance("older", "alice", T0.minusMillis(1)));
        store.insert(instance("exactly", "alice", T0));
        store.insert(instance("newer", "bob", T0.plusMillis(1)));
        assertThat(store.expireIdle(T0)).isEqualTo(1);
        assertThat(store.load("older")).isEmpty();
        assertThat(store.load("exactly")).isPresent();
        assertThat(store.load("newer")).isPresent();
        assertThat(store.expireIdle(T0)).isZero();
    }

    @Test
    void aTouchSavesAnInstanceFromExpiry() {
        store.insert(instance("id-1", "alice", T0.minusSeconds(600)));
        store.touch("id-1", T0.plusSeconds(1));
        assertThat(store.expireIdle(T0)).isZero();
        assertThat(store.load("id-1")).isPresent();
    }

    // ── trimOwner ──────────────────────────────────────────────────────────

    @Test
    void trimOwnerKeepsTheMostRecentlyTouchedAndCountsTheRest() {
        for (int i = 1; i <= 5; i++) store.insert(instance("a" + i, "alice", T0.plusSeconds(i)));
        store.insert(instance("b1", "bob", T0.minusSeconds(100)));
        store.touch("a1", T0.plusSeconds(100));   // the oldest is now the most recent

        assertThat(store.trimOwner("alice", 2)).isEqualTo(3);
        assertThat(store.load("a1")).isPresent();
        assertThat(store.load("a5")).isPresent();
        assertThat(store.load("a2")).isEmpty();
        assertThat(store.load("a3")).isEmpty();
        assertThat(store.load("a4")).isEmpty();
        assertThat(store.load("b1")).as("somebody else's").isPresent();
    }

    @Test
    void trimOwnerWithRoomToSpareRemovesNothing() {
        store.insert(instance("a1", "alice", T0));
        store.insert(instance("a2", "alice", T0.plusSeconds(1)));
        assertThat(store.trimOwner("alice", 2)).isZero();
        assertThat(store.trimOwner("alice", 5)).isZero();
        assertThat(store.trimOwner("nobody", 0)).isZero();
        assertThat(store.load("a1")).isPresent();
    }

    @Test
    void trimOwnerToZeroRemovesAllOfTheOwner() {
        store.insert(instance("a1", "alice", T0));
        store.insert(instance("a2", "alice", T0.plusSeconds(1)));
        assertThat(store.trimOwner("alice", 0)).isEqualTo(2);
        assertThat(store.load("a2")).isEmpty();
    }

    // ── restart ────────────────────────────────────────────────────────────

    @Test
    void aReopenedStoreServesWhatWasStored() {
        store.insert(instance("kept"));
        ViewInstance next = instance("kept");
        next.setVersion(2);
        store.update(next, 1);
        store.insert(instance("gone"));
        store.delete("gone");
        ViewStateStore reopened = reopenedStore();
        assumeTrue(reopened != null, "nothing survives a restart");

        assertThat(reopened.load("kept")).contains(next);
        assertThat(reopened.load("gone")).isEmpty();
        ViewInstance after = instance("kept");
        after.setVersion(3);
        assertThatThrownBy(() -> reopened.update(after, 1)).isInstanceOf(VersionConflictException.class);
        reopened.update(after, 2);
        assertThat(reopened.load("kept")).contains(after);
    }

    @SuiRoute("/contract-counter")
    public static class CounterView extends SuiView<CounterView.State> {
        public static class State {
            int count;
        }

        @Override
        protected State initialState(RouteParams params) {
            return new State();
        }

        @Override
        protected UiNode render(State s) {
            return UiStack.of("root")
                    .child(UiText.of("count", "Clicked " + s.count + " times"))
                    .child(on(UiAction.primary("inc", "+1")).click(e -> s.count++));
        }
    }

    @Test
    void aViewGoesOnWhereItWasOnANewEngineOverTheSameStorage() throws Exception {
        SuiViewEngine first = engine(store);
        SuiViewEngine.PageResponse opened = first.open("/contract-counter", RouteParams.empty(), "alice", null);
        String id = opened.page().getNavigate().substring(opened.page().getNavigate().indexOf("_v=") + 3);
        click(first, id);
        click(first, id);
        ViewStateStore reopened = reopenedStore();
        assumeTrue(reopened != null, "nothing survives a restart");

        SuiViewEngine second = engine(reopened);
        SuiViewEngine.PageResponse shown = second.show(id, "alice", null);
        assertThat(MAPPER.writeValueAsString(shown.page())).contains("Clicked 2 times");
        SuiViewEngine.Response clicked = click(second, id);
        assertThat(clicked).isInstanceOf(SuiViewEngine.PatchResponse.class);
        assertThat(reopened.load(id).orElseThrow().getStateJson()).contains("\"count\":3");
    }

    private static SuiViewEngine engine(ViewStateStore store) {
        var engine = new SuiViewEngine(MAPPER, store, SuiViewSettings.defaults());
        engine.register(CounterView::new);
        return engine;
    }

    private static SuiViewEngine.Response click(SuiViewEngine engine, String id) {
        return engine.event(id, "inc", "click", null, Map.of(), List.of(), "alice",
                SuiViewEngine.ToastDelivery.INLINE, null);
    }
}
