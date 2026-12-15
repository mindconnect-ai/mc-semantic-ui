package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiEventSink;
import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.endpoint.UiUploadedFile;
import ai.mindconnect.ui.model.UiPage;
import ai.mindconnect.ui.model.UiPatch;
import ai.mindconnect.ui.model.UiToast;
import ai.mindconnect.ui.model.UiTrigger;
import ai.mindconnect.ui.stateful.push.InMemoryPushBus;
import ai.mindconnect.ui.stateful.push.PushBus;
import ai.mindconnect.ui.stateful.store.VersionConflictException;
import ai.mindconnect.ui.stateful.store.ViewInstance;
import ai.mindconnect.ui.stateful.store.ViewStateStore;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Drives view instances: opens them, shows them again, applies events. Has
 * no idea about HTTP — {@link SuiViewEndpoint} translates calls into these
 * and the results into responses.
 *
 * <p>One event, start to finish: load the instance → check the owner →
 * instantiate the view class → deserialise the state → render once so the
 * listeners are bound → run the handler → render again → diff against the
 * page the client has → keep state, page and a bumped version → answer with
 * the patch (or the page, when the diff says so or the handler navigated).
 *
 * <p>Where the instance is loaded from and kept follows
 * {@link SuiViewSettings#stateLocation()}: a {@link ViewStateStore} on the
 * server, or a signed packet the client brings along. A reference names it —
 * the instance id, or the packet.
 *
 * <p>Events on one instance are serialised within this JVM by a lock; across
 * JVMs the store's version check catches the race, and the event is applied
 * once more against the fresh state before giving up.
 *
 * <p>Idle instances are swept on the next call after every
 * {@link SuiViewSettings#reapInterval()}; the engine owns no thread for that.
 *
 * <p><b>Push.</b> A page whose render mounted listeners of a {@link Topic}
 * names a push stream in its {@code activeStreams}. A topic {@link #publish}ed
 * on the {@link PushBus} reaches the streams of the pages that listen to it as
 * a trigger event naming the topic, {@code <instance>/}{@value #TOPIC_NODE}{@code /<topic>};
 * the page fires it, the topic's listeners run like any other listener, and
 * the answer is the patch. The open streams of this node and their heartbeats are kept
 * by a {@link PushBroker}, which has threads of its own.
 */
public final class SuiViewEngine {

    /** What the client gets back. */
    public sealed interface Response permits PageResponse, PatchResponse, RedirectResponse {
    }

    /**
     * A whole page: a fresh instance, a reload, a diff too large, or a
     * navigation to another view. {@code headers} go with the answer.
     */
    public record PageResponse(UiPage page, long version, Map<String, String> headers) implements Response {
    }

    /** The difference since the client's last page. {@code headers} go with the answer. */
    public record PatchResponse(UiPatch patch, long version, Map<String, String> headers) implements Response {
    }

    /** The handler navigated somewhere no view answers to; the web layer redirects. */
    public record RedirectResponse(String url) implements Response {
    }

    /** How the web layer wants toasts delivered on an event. */
    public enum ToastDelivery {
        /** In the response (a patch or page carrying them). */
        INLINE,
        /** Kept with the instance and shown by the page the redirect lands on (the no-JS path); lost when the client keeps the state. */
        DEFERRED
    }

    /** The node id of the event a page fires when a topic it listens to was published; the event is the topic. */
    public static final String TOPIC_NODE = "sui-topic";
    /** The client's name for a page's push stream is this and the page id. */
    public static final String PUSH_CHANNEL_PREFIX = "sui-push-";

    private static final int LOCKS = 64;
    private static final String MODEL = "model";
    private static final String FORMS = "forms";
    private static final String DIALOGS = "dialogs";
    /** Marks the state of an instance just opened and not shown since: its first show is no "shown again". */
    private static final String NOT_SHOWN = "notShown";

    private final ObjectMapper pageMapper;
    private final ObjectMapper stateMapper;
    private final Map<String, View> views = new LinkedHashMap<>();
    private final ViewStateHolder holder;
    private final SuiViewSettings settings;
    private final TreeDiff diff;
    private final Clock clock;
    private final AtomicReference<Instant> nextReap;
    private final ReentrantLock[] locks = new ReentrantLock[LOCKS];
    private final PushBus bus;
    private final PushBroker broker;

    /** A registered view: its class, as the stored instance names it, and how to make one. */
    private record View(Class<?> type, Supplier<? extends SuiView<?>> factory) {
    }

    /**
     * @param store where instances live when the settings keep them on the server; unused when the client keeps them
     * @throws IllegalStateException the client is to keep the state, and the settings have no key to sign it with
     */
    public SuiViewEngine(ObjectMapper mapper, ViewStateStore store, SuiViewSettings settings) {
        this(mapper, store, settings, Clock.systemUTC());
    }

    public SuiViewEngine(ObjectMapper mapper, ViewStateStore store, SuiViewSettings settings, Clock clock) {
        this(mapper, store, new InMemoryPushBus(), settings, clock);
    }

    /** @param bus carries published topics to the pages; the in-memory one reaches this node only */
    public SuiViewEngine(ObjectMapper mapper, ViewStateStore store, PushBus bus, SuiViewSettings settings, Clock clock) {
        this.pageMapper = mapper;
        // State classes are the application's plain POJOs: package-private
        // fields are the natural way to write them, and a state class that
        // gained a field since an instance was stored should still load.
        this.stateMapper = mapper.copy()
                .setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                // A model whose fields are all transient stores as {}.
                .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
                // Exact decimals: a model's 19.90 must come back as 19.90, not as the double 19.9.
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));
        this.holder = switch (settings.stateLocation()) {
            case SERVER -> new ServerViewStateHolder(store, settings, mapper, clock);
            case CLIENT -> new ClientViewStateHolder(settings, mapper, clock);
        };
        this.settings = settings;
        this.diff = new TreeDiff(mapper, settings.fullPageThreshold());
        this.clock = clock;
        this.nextReap = new AtomicReference<>(clock.instant().plus(settings.reapInterval()));
        for (int i = 0; i < LOCKS; i++) locks[i] = new ReentrantLock();
        this.bus = Objects.requireNonNull(bus, "bus");
        this.broker = new PushBroker(bus, clock);
    }

    public SuiViewSettings settings() {
        return settings;
    }

    // ── views ──────────────────────────────────────────────────────────────

    /**
     * Adds the view {@code factory} makes, at the route its class declares
     * with {@link SuiRoute}. The factory is called once here, to learn the
     * class, and then once per call the view answers.
     *
     * @return the route
     */
    public synchronized String register(Supplier<? extends SuiView<?>> factory) {
        Class<?> type = factory.get().getClass();
        String route = SuiView.routeOf(type);
        if (!route.startsWith("/")) {
            throw new IllegalArgumentException("@SuiRoute on " + type.getName() + " must start with '/'");
        }
        View existing = views.get(route);
        if (existing != null && existing.type() != type) {
            throw new IllegalStateException("route " + route + " is claimed by both "
                    + existing.type().getName() + " and " + type.getName());
        }
        views.put(route, new View(type, factory));
        return route;
    }

    /** The routes of the registered views, in the order they were registered. */
    public synchronized Set<String> routes() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(views.keySet()));
    }

    public synchronized boolean hasRoute(String route) {
        return views.containsKey(route);
    }

    private synchronized View view(String route) {
        return views.get(route);
    }

    // ── open / show ────────────────────────────────────────────────────────

    /**
     * Creates an instance of the view at {@code route} for {@code owner} and
     * renders it. The page's {@code navigate} is the instance's own address,
     * so the SPA lands on it and the SSR path can redirect there.
     *
     * @param request the call being answered, for {@link ViewContext#request()}; may be null
     */
    public PageResponse open(String route, RouteParams params, String owner, UiRequest request) {
        return open(route, params, owner, request, false);
    }

    /**
     * {@link #open(String, RouteParams, String, UiRequest)} for a client that
     * is sent to the instance's address next ({@code redirected}) — a browser
     * without script: the {@link #show} that redirect lands on is the page's
     * first display, not a reload, and runs no topic listener.
     */
    public PageResponse open(String route, RouteParams params, String owner, UiRequest request, boolean redirected) {
        return open(route, params, owner, request, List.of(), redirected);
    }

    /** {@link #open}, with toasts to keep for the page a no-JS redirect lands on. */
    private PageResponse open(String route, RouteParams params, String owner, UiRequest request,
                              List<UiToast> pendingToasts, boolean redirected) {
        Objects.requireNonNull(owner, "owner");
        reapIfDue();
        View registered = view(route);
        if (registered == null) throw new StatefulException.UnknownRoute(route);
        params = params == null ? RouteParams.empty() : params;
        ViewInstance instance = holder.create(route, registered.type(), owner, params);

        @SuppressWarnings("unchecked")
        SuiView<Object> view = (SuiView<Object>) registered.factory().get();
        ViewContext ctx = context(instance, request);
        view.attach(ctx);
        Object model = view.newModel(params);
        SuiView.Rendered rendered = view.doRender(model);
        JsonNode pageJson = pageJson(rendered, ctx);

        instance.setStateJson(writeState(model, view, redirected));
        instance.setPageJson(write(pageJson));
        if (!pendingToasts.isEmpty()) instance.setPendingToastsJson(write(pageMapper.valueToTree(pendingToasts)));
        holder.keepNew(instance);

        UiPage page = toPage(pageJson);
        view.drainIntents().toasts().forEach(page::toast);
        return pageResponse(page, instance, rendered.topics());
    }

    /**
     * Renders an existing instance again — a reload, the back button, the
     * redirect after a no-JS event. Re-renders rather than replaying the
     * cached page, because the data behind the view may have moved on.
     */
    public PageResponse show(String reference, String owner, UiRequest request) {
        reapIfDue();
        ReentrantLock lock = lockFor(reference);
        lock.lock();
        try {
            ViewInstance instance = holder.load(reference, owner);
            Loaded loaded = instantiate(instance, request);
            SuiView.Rendered rendered = loaded.view.doRender(loaded.model);
            // Shown again: what the page listens to may have been published meanwhile. Not on the
            // first show of an instance just opened — the redirect after the open —: the open loaded it.
            if (!loaded.notShown() && !rendered.topics().isEmpty()) {
                var shown = new UiEvent(TOPIC_NODE, "shown", null, Map.of(), List.of(), loaded.ctx.principal())
                        .withForms(loaded.view.forms());
                for (String topic : rendered.topics()) {
                    try {
                        rendered.topicHandler(topic).handle(shown);
                    } catch (Exception e) {
                        throw new StatefulException.HandlerFailed(TOPIC_NODE, topic, e);
                    }
                }
                rendered = loaded.view.doRender(loaded.model);
            }
            JsonNode pageJson = pageJson(rendered, loaded.ctx);

            List<UiToast> pending = readToasts(instance.getPendingToastsJson());
            long next = instance.getVersion() + 1;
            instance.setVersion(next);
            instance.setStateJson(writeState(loaded.model, loaded.view, false));
            instance.setPageJson(write(pageJson));
            instance.setPendingToastsJson(null);
            holder.keep(instance, next - 1);
            broker.update(holder.pageId(instance), rendered.topics());

            UiPage page = toPage(pageJson);
            pending.forEach(page::toast);
            loaded.view.drainIntents().toasts().forEach(page::toast);
            return pageResponse(page, instance, rendered.topics());
        } finally {
            lock.unlock();
        }
    }

    // ── events ─────────────────────────────────────────────────────────────

    /**
     * Applies one event and answers with what the client needs to catch up.
     *
     * @param rowId       the row a row action was fired on, else {@code null}
     * @param payload     the harvested form values
     * @param attachments files of an upload event
     * @param owner       who is asking; must match the instance's owner
     * @param toasts      whether toasts ride in the response or wait for the redirect
     * @param request     the call being answered, for {@link ViewContext#request()}; may be null
     */
    public Response event(String reference, String nodeId, String event, String rowId,
                          Map<String, Object> payload, List<UiUploadedFile> attachments,
                          String owner, ToastDelivery toasts, UiRequest request) {
        reapIfDue();
        ReentrantLock lock = lockFor(reference);
        lock.lock();
        try {
            try {
                return applyEvent(reference, nodeId, event, rowId, payload, attachments, owner, toasts, request);
            } catch (VersionConflictException first) {
                // Another node applied something in between: once more against
                // what is stored now. Handlers are HTTP handlers, so they are
                // expected to cope with being run on a state they did not see.
                try {
                    return applyEvent(reference, nodeId, event, rowId, payload, attachments, owner, toasts, request);
                } catch (VersionConflictException second) {
                    throw new StatefulException.Stale(reference);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    private Response applyEvent(String reference, String nodeId, String event, String rowId,
                                Map<String, Object> payload, List<UiUploadedFile> attachments,
                                String owner, ToastDelivery toastDelivery, UiRequest request) {
        ViewInstance instance = holder.load(reference, owner);
        Loaded loaded = instantiate(instance, request);
        SuiView<Object> view = loaded.view;

        // Render #1 binds the listeners. Being a function of the stored model,
        // it is also the page the client got — which the holder can tell.
        SuiView.Rendered before = view.doRender(loaded.model);
        JsonNode oldPage = holder.pageShown(instance, () -> pageJson(before, loaded.ctx));
        UiEventHandler handler = before.handler(nodeId, event);
        boolean topic = TOPIC_NODE.equals(nodeId);
        if (topic) handler = before.topicHandler(event);
        // The control is gone — an event queued behind the one that removed it, a
        // second click on a dialog's backdrop or on Save: nothing to do, and the
        // answer is the (usually empty) difference, never an error.
        if (handler == null) handler = e -> { };
        var uiEvent = new UiEvent(nodeId, event, rowId, payload, attachments, loaded.ctx.principal())
                .withForms(view.forms());
        try {
            handler.handle(uiEvent);
        } catch (Exception e) {
            view.drainIntents();
            throw new StatefulException.HandlerFailed(nodeId, event, e);
        }
        SuiView.Intents intents = view.drainIntents();
        // The screen holds what the user typed into the fields the handler read: the diff is against it.
        oldPage = PageAsTyped.of(oldPage, uiEvent.readValues(), pageMapper);

        // Render #2 is what the client should see now.
        SuiView.Rendered after = view.doRender(loaded.model);
        JsonNode newPage = pageJson(after, loaded.ctx);

        long expected = instance.getVersion();
        instance.setVersion(expected + 1);
        instance.setStateJson(writeState(loaded.model, view, false));
        instance.setPageJson(write(newPage));
        if (toastDelivery == ToastDelivery.DEFERRED && !intents.toasts().isEmpty()) {
            instance.setPendingToastsJson(write(pageMapper.valueToTree(intents.toasts())));
        }
        holder.keep(instance, expected);
        String pageId = holder.pageId(instance);
        broker.update(pageId, after.topics());
        if (topic) broker.refreshed(pageId, event);

        if (intents.navigateTo() != null) {
            return navigation(intents.navigateTo(), owner, intents.toasts(), toastDelivery, request);
        }

        TreeDiff.Result result = diff.diff(oldPage, newPage);
        // A page that listens to a topic for the first time needs its push stream, and
        // only a page answer opens one: a patch cannot name a stream.
        boolean opensStream = before.topics().isEmpty() && !after.topics().isEmpty();
        if (result.fullPage() || opensStream) {
            UiPage page = toPage(newPage);
            if (toastDelivery == ToastDelivery.INLINE) intents.toasts().forEach(page::toast);
            return pageResponse(page, instance, after.topics());
        }
        UiPatch patch = result.patch();
        if (toastDelivery == ToastDelivery.INLINE) intents.toasts().forEach(patch::toast);
        return new PatchResponse(patch, instance.getVersion(), holder.answerHeaders(instance));
    }

    /**
     * A handler asked to leave. A registered route is opened right here, so
     * the SPA receives the target page in the same response; anything else is
     * a redirect the web layer performs.
     */
    private Response navigation(String url, String owner, List<UiToast> toasts, ToastDelivery delivery,
                                UiRequest request) {
        URI uri = URI.create(url);
        String path = uri.getPath();
        if (uri.getHost() == null && path != null && hasRoute(path)) {
            RouteParams params = QueryStrings.parse(uri.getRawQuery());
            // Deferred toasts wait on the new instance, whose page the redirect shows.
            // Deferred means no script: the web layer redirects to the new page, whose show is its first.
            boolean deferred = delivery == ToastDelivery.DEFERRED;
            PageResponse opened = open(path, params, owner, request, deferred ? toasts : List.of(), deferred);
            if (delivery == ToastDelivery.INLINE) toasts.forEach(opened.page()::toast);
            return opened;
        }
        return new RedirectResponse(url);
    }

    // ── push ───────────────────────────────────────────────────────────────

    /**
     * Tells every open page that listens to {@code topic} to run its
     * listeners and fetch the difference. From any thread; returns at once.
     */
    public void publish(Topic topic) {
        Objects.requireNonNull(topic, "topic");
        bus.publish(topic.name());
    }

    /** The page a push stream request is for, what it listens to, and the trigger it fires per topic. */
    public record PushPage(String pageId, String channelId, Set<String> topics, Function<String, UiTrigger> triggerOf) {
    }

    /**
     * The page the push stream {@code request} asks for, when it belongs to
     * {@code owner}, with the topics its render declares — never topics the
     * request names.
     *
     * @throws StatefulException.UnknownInstance unknown, expired, somebody else's or not to be trusted
     */
    public PushPage pushPage(UiRequest request, String owner) {
        ViewStateHolder.PushPage page = holder.pushPage(request, owner, instance -> {
            Loaded loaded = instantiate(instance, request);
            return loaded.view.doRender(loaded.model).topics();
        });
        String instanceId = page.instanceId();
        return new PushPage(page.pageId(), PUSH_CHANNEL_PREFIX + page.pageId(), page.topics(),
                topic -> UiTrigger.api("POST", settings.eventRoute().url(instanceId, TOPIC_NODE, topic)));
    }

    /** How many push streams are open on this node. */
    int pushConnections() {
        return broker.connections();
    }

        /** Keeps {@code sink} as the open push stream of {@code page} until it closes. */
    public void connect(PushPage page, UiEventSink sink) {
        broker.connect(page.pageId(), page.topics(), page.triggerOf(), sink);
    }

    // ── housekeeping ───────────────────────────────────────────────────────

    /** Drops instances idle for longer than the configured timeout; returns how many. */
    public int reap() {
        return holder.expireIdle(clock.instant().minus(settings.idleTimeout()));
    }

    /** {@link #reap()}, when the reap interval has passed since the last one; one caller does it. */
    private void reapIfDue() {
        if (settings.reapInterval().isZero() || settings.reapInterval().isNegative()) return;
        Instant now = clock.instant();
        Instant due = nextReap.get();
        if (now.isBefore(due) || !nextReap.compareAndSet(due, now.plus(settings.reapInterval()))) return;
        reap();
    }

    /** Forgets an instance — e.g. on logout. Nothing to forget when the client keeps the state. */
    public void discard(String reference) {
        holder.discard(reference);
    }

    /** The instance's own address, or {@code null} when it is gone or the server does not know it. */
    public String addressOf(String reference) {
        return holder.addressOf(reference);
    }

    /** What names an instance in a page's address, or {@code null}: the instance parameter, unless the client keeps the state. */
    public String referenceInAddress(UiRequest request) {
        return holder.referenceInAddress(request);
    }

    /** What names the instance an event is for: the id in the event URL, or the packet the client sent. */
    public String referenceInEvent(UiRequest request) {
        return holder.referenceInEvent(request);
    }

    // ── internals ──────────────────────────────────────────────────────────

    private record Loaded(SuiView<Object> view, Object model, ViewContext ctx, boolean notShown) {
    }

    /** The view the instance was made by, with its state; an instance whose route now names another view is gone. */
    private Loaded instantiate(ViewInstance instance, UiRequest request) {
        View registered = view(instance.getRoute());
        if (registered == null || !registered.type().getName().equals(instance.getViewClass())) {
            throw new StatefulException.UnknownInstance(instance.getId(), instance.getRoute());
        }
        @SuppressWarnings("unchecked")
        SuiView<Object> view = (SuiView<Object>) registered.factory().get();
        ViewContext ctx = context(instance, request);
        view.attach(ctx);
        JsonNode stored = readTree(instance.getStateJson());
        view.useForms(new PageForms(readForms(stored.get(FORMS))));
        view.useDialogs(new PageDialogs(readDialogs(stored.get(DIALOGS)), this::readDialogModel));
        return new Loaded(view, readModel(stored.get(MODEL), registered.type()), ctx, stored.path(NOT_SHOWN).asBoolean(false));
    }

    private ViewContext context(ViewInstance instance, UiRequest request) {
        String owner = instance.getOwner();
        String principal = owner != null && owner.startsWith(Owners.SESSION_PREFIX) ? null : owner;
        return new ViewContext(instance.getId(), instance.getRoute(), holder.address(instance), settings, principal, request);
    }

    /**
     * A page answer: the client is told to fire its triggers one after the
     * other — every patch is computed against the page the previous answer
     * left, so it must be applied after it —, what to send back and, when the
     * page listens to a topic, where its push stream is; the answer
     * carries the holder's headers.
     */
    private PageResponse pageResponse(UiPage page, ViewInstance instance, Set<String> topics) {
        page.setSequentialTriggers(true);
        Map<String, String> sendBack = holder.requestHeaders(instance);
        if (!sendBack.isEmpty()) page.setRequestHeaders(new LinkedHashMap<>(sendBack));
        if (!topics.isEmpty()) {
            page.setActiveStreams(List.of(UiPage.ActiveStream.of(PUSH_CHANNEL_PREFIX + holder.pageId(instance),
                    holder.pushAddress(instance, topics), "Live updates", holder.address(instance))));
        }
        return new PageResponse(page, instance.getVersion(), holder.answerHeaders(instance));
    }

    /** The page as JSON, with per-call ids made stable — the one shape everything else derives from. */
    private JsonNode pageJson(SuiView.Rendered rendered, ViewContext ctx) {
        UiPage page = UiPage.of(ctx.instanceUrl(), rendered.node());
        page.setTitle(rendered.title());
        if (!rendered.dialogs().isEmpty()) {
            page.setDialogs(new ArrayList<>(rendered.dialogs()));
        }
        return PageIds.complete(IdStabilizer.stabilize(pageMapper.valueToTree(page)));
    }

    private UiPage toPage(JsonNode json) {
        try {
            return pageMapper.treeToValue(json, UiPage.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("page JSON does not deserialise as UiPage", e);
        }
    }

    private ReentrantLock lockFor(String reference) {
        return locks[Math.floorMod(Objects.hashCode(reference), LOCKS)];
    }

    /**
     * The view state as stored: the model — {@code transient} fields left
     * out — and, next to it, what the framework keeps: the input forms keep,
     * and the open dialogs with the model each was opened with:
     * {@code {"model":{…},"forms":{"customer-edit.form":{"input":{…}}},"dialogs":{"customer-edit":{…}}}};
     * an instance just opened and not shown since carries {@code "notShown":true}.
     */
    private String writeState(Object model, SuiView<?> view, boolean notShown) {
        try {
            var state = stateMapper.createObjectNode();
            state.set(MODEL, stateMapper.valueToTree(model));
            if (notShown) state.put(NOT_SHOWN, true);
            Map<String, FormState> forms = view.forms().pending();
            if (!forms.isEmpty()) state.set(FORMS, stateMapper.valueToTree(forms));
            if (!view.dialogs().isEmpty()) {
                var dialogs = state.putObject(DIALOGS);
                view.dialogs().stored(stateMapper::valueToTree).forEach(dialogs::set);
            }
            return stateMapper.writeValueAsString(state);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new IllegalStateException("the model is not JSON-serialisable: " + model.getClass().getName()
                    + " — mark what should not be stored transient", e);
        }
    }

    private JsonNode readTree(String json) {
        try {
            return stateMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored view state is no JSON", e);
        }
    }

    private Object readModel(JsonNode json, Class<?> viewClass) {
        JavaType type = stateMapper.constructType(StateTypes.resolve(viewClass));
        try {
            return stateMapper.treeToValue(json, type);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new IllegalStateException("stored model does not load as " + type, e);
        }
    }

    private Map<String, JsonNode> readDialogs(JsonNode json) {
        Map<String, JsonNode> dialogs = new LinkedHashMap<>();
        if (json != null && json.isObject()) json.fields().forEachRemaining(e -> dialogs.put(e.getKey(), e.getValue()));
        return dialogs;
    }

    private Object readDialogModel(JsonNode json, java.lang.reflect.Type type) {
        JavaType javaType = stateMapper.constructType(type);
        try {
            return stateMapper.treeToValue(json, javaType);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new IllegalStateException("a stored dialog's model does not load as " + javaType, e);
        }
    }

    private Map<String, FormState> readForms(JsonNode json) {
        if (json == null || json.isNull()) return null;
        try {
            return stateMapper.treeToValue(json, stateMapper.getTypeFactory()
                    .constructMapType(LinkedHashMap.class, String.class, FormState.class));
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return null; // kept input is a convenience: losing it shows the model's values
        }
    }

    private String write(JsonNode json) {
        try {
            return pageMapper.writeValueAsString(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<UiToast> readToasts(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return pageMapper.readValue(json, pageMapper.getTypeFactory()
                    .constructCollectionType(List.class, UiToast.class));
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }
}
