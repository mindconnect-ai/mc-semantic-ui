package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.stateful.store.ViewInstance;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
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
 * of the page the client got, and the state; the signature is HMAC-SHA256
 * over {@code 1.<body>}, both base64url. It is signed, not encrypted — the
 * client can read the state. The owner travels as a keyed hash, so a packet
 * names nobody.
 *
 * <p>A packet that is missing, forged, somebody else's, too old or for a view
 * the route no longer names is an unknown instance, as an expired one is on
 * the server; a forged one is logged once, without its content.
 */
final class ClientViewStateHolder implements ViewStateHolder {

    /** Every client instance has this id: the event URL needs one, the packet names the instance. */
    static final String INSTANCE_ID = "client";

    private static final String FORMAT = "1";
    private static final String ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final System.Logger LOG = System.getLogger(ClientViewStateHolder.class.getName());

    /** A client instance as one call has it: besides the instance, what the packet said and will say. */
    private static final class ClientViewInstance extends ViewInstance {
        String address;
        String shownPageHash;
        String packet;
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
        this.mapper = mapper;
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
        JsonNode content = open(packet);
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
        content.set("s", read(instance.getStateJson()));
        String signed = FORMAT + "." + ENCODER.encodeToString(deflate(write(content).getBytes(StandardCharsets.UTF_8)));
        String packet = signed + "." + ENCODER.encodeToString(sign(signed));
        if (packet.length() > settings.maxClientStateBytes()) {
            throw new IllegalStateException("view " + instance.getViewClass() + " hands the client " + packet.length()
                    + " bytes of state, over the limit of " + settings.maxClientStateBytes()
                    + " (SuiViewSettings.maxClientStateBytes): keep less in its state, or keep its state on the server");
        }
        instance.packet = packet;
    }

    /** The packet's content when its signature holds, else {@code null}. */
    private JsonNode open(String packet) {
        int last = packet.lastIndexOf('.');
        if (last < 0 || !packet.startsWith(FORMAT + ".")) return null;
        String signed = packet.substring(0, last);
        try {
            byte[] signature = DECODER.decode(packet.substring(last + 1));
            if (!MessageDigest.isEqual(signature, sign(signed))) return null;
            byte[] json = inflate(DECODER.decode(signed.substring(FORMAT.length() + 1)));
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

    private static StatefulException.UnknownInstance unknown(String route) {
        return new StatefulException.UnknownInstance(INSTANCE_ID, route);
    }
}
