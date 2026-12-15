package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.stateful.store.ViewInstance;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Instances in the client: after every call the client gets the whole
 * instance as a signed packet in {@link SuiViewEndpoint#STATE_HEADER}, and
 * sends it back with the next event. The server keeps nothing.
 *
 * <p>The packet is {@code 1.<body>.<signature>}: the body is the deflated
 * JSON of route, view class, address, owner tag, version, issue time, a hash
 * of the page the client got, a random page id and the state; the signature is HMAC-SHA256
 * over {@code 1.<body>}, both base64url. It is signed, not encrypted — the
 * client can read the state. The owner travels as a keyed hash, so a packet
 * names nobody.
 *
 * <p>A packet that is missing, forged, somebody else's, too old or for a view
 * the route no longer names is an unknown instance, as an expired one is on
 * the server; a forged one is logged once, without its content.
 *
 * <p>A page with subscriptions opens its push stream at an address carrying a
 * token signed with the same key, {@code p1.<body>.<signature>}: page id,
 * owner tag, issue time and the topics the render declared. The stream is
 * served only to that owner and only for those topics; nothing is kept.
 */
final class ClientViewStateHolder implements ViewStateHolder {

    /** Every client instance has this id: the event URL needs one, the packet names the instance. */
    static final String INSTANCE_ID = "client";

    private static final String FORMAT = "1";
    private static final String PUSH_FORMAT = "p1";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final System.Logger LOG = System.getLogger(ClientViewStateHolder.class.getName());

    /** A client instance as one call has it: besides the instance, what the packet said and will say. */
    private static final class ClientViewInstance extends ViewInstance {
        String address;
        String shownPageHash;
        String packet;
        String pageId;
    }

    private final SuiViewSettings settings;
    private final SecretKey key;
    private final ObjectMapper mapper;
    private final Clock clock;

    ClientViewStateHolder(SuiViewSettings settings, ObjectMapper mapper, Clock clock) {
        if (settings.clientStateKey() == null) {
            throw new IllegalStateException("view state kept in the client needs a key to sign it with: "
                    + "SuiViewSettings.withClientStateKey(…), at least 32 random bytes, the same on every node");
        }
        this.settings = settings;
        this.key = settings.clientStateKey();
        // Exact decimals: a model's 19.90 must come back as 19.90, not as the double 19.9.
        this.mapper = mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));
        this.clock = clock;
        mac(); // a key the JDK cannot use fails here, not on the first call
    }

    @Override
    public ViewInstance create(String route, Class<?> viewClass, String owner, RouteParams params) {
        var instance = new ClientViewInstance();
        instance.setId(INSTANCE_ID);
        instance.setRoute(route);
        instance.setViewClass(viewClass.getName());
        instance.setOwner(owner);
        instance.setVersion(1);
        instance.setCreatedAt(clock.instant());
        instance.setTouchedAt(instance.getCreatedAt());
        instance.address = route + QueryStrings.format(params);
        instance.pageId = newPageId();
        return instance;
    }

    @Override
    public String address(ViewInstance instance) {
        return ((ClientViewInstance) instance).address;
    }

    @Override
    public void keepNew(ViewInstance instance) {
        seal((ClientViewInstance) instance);
    }

    @Override
    public void keep(ViewInstance instance, long expectedVersion) {
        seal((ClientViewInstance) instance);
    }

    @Override
    public String referenceInAddress(UiRequest request) {
        return null; // the address names a view, never an instance
    }

    @Override
    public String referenceInEvent(UiRequest request) {
        return request.header(SuiViewEndpoint.STATE_HEADER);
    }

    @Override
    public ViewInstance load(String packet, String owner) {
        if (packet == null || packet.isBlank()) throw unknown(null);
        JsonNode content = open(FORMAT, packet);
        if (content == null) {
            LOG.log(System.Logger.Level.WARNING, "refused a view state packet that failed its signature check");
            throw unknown(null);
        }
        String route = content.path("r").asText(null);
        if (!ownerTag(owner).equals(content.path("o").asText())) throw unknown(null);
        Instant issued = Instant.ofEpochSecond(content.path("t").asLong());
        if (issued.plus(settings.idleTimeout()).isBefore(clock.instant())) throw unknown(route);

        var instance = new ClientViewInstance();
        instance.setId(INSTANCE_ID);
        instance.setRoute(route);
        instance.setViewClass(content.path("c").asText(null));
        instance.setOwner(owner);
        instance.setVersion(content.path("v").asLong());
        instance.setStateJson(content.path("s").toString());
        instance.setTouchedAt(issued);
        instance.address = content.path("a").asText(route);
        instance.shownPageHash = content.path("h").asText();
        instance.pageId = content.path("p").asText(newPageId());
        return instance;
    }

    @Override
    public JsonNode pageShown(ViewInstance instance, Supplier<JsonNode> pageOfLoadedState) {
        JsonNode page = pageOfLoadedState.get();
        // Unchanged data renders the page the client got; changed data a page it has not seen.
        return hash(write(page)).equals(((ClientViewInstance) instance).shownPageHash) ? page : null;
    }

    @Override
    public Map<String, String> answerHeaders(ViewInstance instance) {
        return Map.of(SuiViewEndpoint.STATE_HEADER, ((ClientViewInstance) instance).packet);
    }

    @Override
    public Map<String, String> requestHeaders(ViewInstance instance) {
        return answerHeaders(instance);
    }

    @Override
    public String addressOf(String packet) {
        return null;
    }

    @Override
    public String pageId(ViewInstance instance) {
        return ((ClientViewInstance) instance).pageId;
    }

    @Override
    public String pushAddress(ViewInstance instance, Set<String> topics) {
        ObjectNode content = mapper.createObjectNode();
        content.put("p", pageId(instance));
        content.put("o", ownerTag(instance.getOwner()));
        content.put("t", clock.instant().getEpochSecond());
        topics.forEach(content.putArray("s")::add);
        return settings.pushRoute().url(INSTANCE_ID) + "?t=" + seal(PUSH_FORMAT, content);
    }

    /** The topics come from the token: the server has no state to render. */
    @Override
    public PushPage pushPage(UiRequest request, String owner, Function<ViewInstance, Set<String>> topicsOfRender) {
        String token = request.query("t");
        JsonNode content = token == null ? null : open(PUSH_FORMAT, token);
        if (content == null) {
            LOG.log(System.Logger.Level.WARNING, "refused a push token that failed its signature check");
            throw unknown(null);
        }
        if (!ownerTag(owner).equals(content.path("o").asText())) throw unknown(null);
        Instant issued = Instant.ofEpochSecond(content.path("t").asLong());
        if (issued.plus(settings.idleTimeout()).isBefore(clock.instant())) throw unknown(null);
        Set<String> topics = new LinkedHashSet<>();
        content.path("s").forEach(topic -> topics.add(topic.asText()));
        return new PushPage(content.path("p").asText(), INSTANCE_ID, topics);
    }

    @Override
    public int expireIdle(Instant idleBefore) {
        return 0;
    }

    @Override
    public void discard(String packet) {
    }

    // ── the packet ─────────────────────────────────────────────────────────

    private void seal(ClientViewInstance instance) {
        ObjectNode content = mapper.createObjectNode();
        content.put("r", instance.getRoute());
        content.put("c", instance.getViewClass());
        content.put("a", instance.address);
        content.put("o", ownerTag(instance.getOwner()));
        content.put("v", instance.getVersion());
        content.put("t", clock.instant().getEpochSecond());
        content.put("h", hash(instance.getPageJson()));
        content.put("p", instance.pageId);
        content.set("s", read(instance.getStateJson()));
        String packet = seal(FORMAT, content);
        if (packet.length() > settings.maxClientStateBytes()) {
            throw new IllegalStateException("view " + instance.getViewClass() + " hands the client " + packet.length()
                    + " bytes of state, over the limit of " + settings.maxClientStateBytes()
                    + " (SuiViewSettings.maxClientStateBytes): mark the model's fields with loaded data transient and "
                    + "fill them in beforeRender, keep fewer rows in it, or keep the state on the server");
        }
        instance.packet = packet;
    }

    /** {@code <format>.<deflated content>.<signature>}. */
    private String seal(String format, JsonNode content) {
        String signed = format + "." + ENCODER.encodeToString(deflate(write(content).getBytes(StandardCharsets.UTF_8)));
        return signed + "." + ENCODER.encodeToString(sign(signed));
    }

    /** The content of what {@link #seal} made in {@code format}, when its signature holds, else {@code null}. */
    private JsonNode open(String format, String packet) {
        int last = packet.lastIndexOf('.');
        if (last < 0 || !packet.startsWith(format + ".")) return null;
        String signed = packet.substring(0, last);
        try {
            byte[] signature = DECODER.decode(packet.substring(last + 1));
            if (!MessageDigest.isEqual(signature, sign(signed))) return null;
            byte[] json = inflate(DECODER.decode(signed.substring(format.length() + 1)));
            return mapper.readTree(json);
        } catch (IllegalArgumentException | IOException malformed) {
            return null;
        }
    }

    private byte[] sign(String text) {
        return mac().doFinal(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Who the packet belongs to, as nobody but this key can recompute it. */
    private String ownerTag(String owner) {
        return ENCODER.encodeToString(Arrays.copyOf(sign("owner:" + owner), 16));
    }

    private Mac mac() {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("the client state key does not work with " + ALGORITHM, e);
        }
    }

    private static String hash(String text) {
        if (text == null) return "";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return ENCODER.encodeToString(Arrays.copyOf(digest, 16));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] deflate(byte[] bytes) {
        var out = new ByteArrayOutputStream();
        try (var deflater = new DeflaterOutputStream(out, new Deflater(Deflater.BEST_COMPRESSION, true))) {
            deflater.write(bytes);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static byte[] inflate(byte[] bytes) throws IOException {
        try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(bytes), new Inflater(true))) {
            return in.readAllBytes();
        }
    }

    private String write(JsonNode json) {
        try {
            return mapper.writeValueAsString(json);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String newPageId() {
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    private static StatefulException.UnknownInstance unknown(String route) {
        return new StatefulException.UnknownInstance(INSTANCE_ID, route);
    }
}
