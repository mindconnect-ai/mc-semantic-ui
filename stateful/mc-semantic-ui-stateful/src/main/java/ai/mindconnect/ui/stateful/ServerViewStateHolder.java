package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.stateful.store.ViewInstance;
import ai.mindconnect.ui.stateful.store.ViewStateStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Instances in a {@link ViewStateStore}: the client holds a random id, in the
 * address ({@code ?_v=…}) and in every event URL. Each answer names the
 * version in {@link SuiViewEndpoint#VERSION_HEADER}, for information only.
 */
final class ServerViewStateHolder implements ViewStateHolder {

    private final ViewStateStore store;
    private final SuiViewSettings settings;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    ServerViewStateHolder(ViewStateStore store, SuiViewSettings settings, ObjectMapper mapper, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.settings = settings;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public ViewInstance create(String route, Class<?> viewClass, String owner, RouteParams params) {
        Instant now = clock.instant();
        var instance = new ViewInstance();
        instance.setId(newInstanceId());
        instance.setRoute(route);
        instance.setViewClass(viewClass.getName());
        instance.setOwner(owner);
        instance.setVersion(1);
        instance.setCreatedAt(now);
        instance.setTouchedAt(now);
        return instance;
    }

    @Override
    public String address(ViewInstance instance) {
        return instance.getRoute() + "?" + settings.instanceParam() + "=" + instance.getId();
    }

    @Override
    public void keepNew(ViewInstance instance) {
        store.insert(instance);
        if (settings.maxInstancesPerOwner() > 0) {
            store.trimOwner(instance.getOwner(), settings.maxInstancesPerOwner());
        }
    }

    @Override
    public void keep(ViewInstance instance, long expectedVersion) {
        instance.setTouchedAt(clock.instant());
        store.update(instance, expectedVersion);
    }

    @Override
    public String referenceInAddress(UiRequest request) {
        return request.query(settings.instanceParam());
    }

    @Override
    public String referenceInEvent(UiRequest request) {
        return request.path("instance");
    }

    @Override
    public ViewInstance load(String instanceId, String owner) {
        ViewInstance instance = instanceId == null ? null : store.load(instanceId).orElse(null);
        if (instance == null || !Objects.equals(instance.getOwner(), owner)) {
            // Somebody else's: indistinguishable from unknown, on purpose.
            throw new StatefulException.UnknownInstance(instanceId, null);
        }
        if (instance.getTouchedAt() != null
                && instance.getTouchedAt().plus(settings.idleTimeout()).isBefore(clock.instant())) {
            store.delete(instanceId);
            throw new StatefulException.UnknownInstance(instanceId, instance.getRoute());
        }
        return instance;
    }

    @Override
    public String pageId(ViewInstance instance) {
        return instance.getId();
    }

    @Override
    public String pushAddress(ViewInstance instance, Set<String> topics) {
        return settings.pushRoute().url(instance.getId());
    }

    /** The topics come from rendering the stored state: the client's address names no topic. */
    @Override
    public PushPage pushPage(UiRequest request, String owner, Function<ViewInstance, Set<String>> topicsOfRender) {
        ViewInstance instance = load(request.path("instance"), owner);
        return new PushPage(instance.getId(), instance.getId(), topicsOfRender.apply(instance));
    }

    @Override
    public JsonNode pageShown(ViewInstance instance, Supplier<JsonNode> pageOfLoadedState) {
        if (instance.getPageJson() == null) return null;
        try {
            return mapper.readTree(instance.getPageJson());
        } catch (JsonProcessingException e) {
            return null; // a broken cache only costs a full page
        }
    }

    @Override
    public Map<String, String> answerHeaders(ViewInstance instance) {
        return Map.of(SuiViewEndpoint.VERSION_HEADER, Long.toString(instance.getVersion()));
    }

    @Override
    public Map<String, String> requestHeaders(ViewInstance instance) {
        return Map.of();
    }

    @Override
    public String addressOf(String instanceId) {
        return instanceId == null ? null : store.load(instanceId).map(this::address).orElse(null);
    }

    @Override
    public int expireIdle(Instant idleBefore) {
        return store.expireIdle(idleBefore);
    }

    @Override
    public void discard(String instanceId) {
        store.delete(instanceId);
    }

    private String newInstanceId() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
