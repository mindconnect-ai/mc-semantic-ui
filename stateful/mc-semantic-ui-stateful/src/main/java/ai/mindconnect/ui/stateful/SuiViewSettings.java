package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRoute;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Duration;
import java.util.Objects;

/**
 * How the stateful views behave; {@link #defaults()} and change what differs:
 *
 * <pre>{@code
 * SuiViewSettings.defaults().withIdleTimeout(Duration.ofMinutes(10)).withMaxInstancesPerOwner(20)
 * }</pre>
 *
 * @param eventBasePath        where listeners post to; a trailing slash is dropped
 * @param instanceParam        the query parameter carrying the instance id
 * @param idleTimeout          an instance untouched this long is dropped; in the client, a packet this old is refused
 * @param maxInstancesPerOwner the most instances one owner keeps, the oldest going first; 0 for no limit
 * @param fullPageThreshold    patch size / page size above which the page is sent instead;
 *                             {@code >= 1} never gives up on a patch
 * @param reapInterval         how often idle instances are swept, on the next call that comes in;
 *                             zero or less never sweeps (an idle instance is still refused when asked for)
 * @param stateLocation        where an instance's state lives between calls
 * @param clientStateKey       signs the state handed to the client; required for {@link StateLocation#CLIENT}
 * @param maxClientStateBytes  the largest packet, encoded, the client is handed; a bigger state is an error
 */
public record SuiViewSettings(String eventBasePath, String instanceParam, Duration idleTimeout,
                              int maxInstancesPerOwner, double fullPageThreshold, Duration reapInterval,
                              StateLocation stateLocation, SecretKey clientStateKey, int maxClientStateBytes) {

    /** Where a view instance's state lives between two calls. */
    public enum StateLocation {
        /**
         * In a {@link ai.mindconnect.ui.stateful.store.ViewStateStore}; the
         * client holds the instance id, in the address.
         */
        SERVER,
        /**
         * In the client, as a signed packet it sends back with every event;
         * the server keeps nothing. Needs the browser client.
         */
        CLIENT
    }

    /** Fits the default request-header limit of Tomcat (8 KB for all headers) with room for cookies. */
    public static final int DEFAULT_MAX_CLIENT_STATE_BYTES = 4096;

    public SuiViewSettings {
        Objects.requireNonNull(eventBasePath, "eventBasePath");
        Objects.requireNonNull(instanceParam, "instanceParam");
        Objects.requireNonNull(idleTimeout, "idleTimeout");
        Objects.requireNonNull(reapInterval, "reapInterval");
        Objects.requireNonNull(stateLocation, "stateLocation");
        if (eventBasePath.endsWith("/")) eventBasePath = eventBasePath.substring(0, eventBasePath.length() - 1);
    }

    public static SuiViewSettings defaults() {
        return new SuiViewSettings("/sui/s", "_v", Duration.ofMinutes(30), 50, 0.6, Duration.ofMinutes(1),
                StateLocation.SERVER, null, DEFAULT_MAX_CLIENT_STATE_BYTES);
    }

    /** The one route every listener posts to. */
    public UiRoute eventRoute() {
        return UiRoute.post(eventBasePath + "/{instance}/{node}/{event}");
    }

    /** Where a page with subscriptions opens its push stream. */
    public UiRoute pushRoute() {
        return UiRoute.get(eventBasePath + "/{instance}/push");
    }

    public SuiViewSettings withEventBasePath(String eventBasePath) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold,
                reapInterval, stateLocation, clientStateKey, maxClientStateBytes);
    }

    public SuiViewSettings withInstanceParam(String instanceParam) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold,
                reapInterval, stateLocation, clientStateKey, maxClientStateBytes);
    }

    public SuiViewSettings withIdleTimeout(Duration idleTimeout) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold,
                reapInterval, stateLocation, clientStateKey, maxClientStateBytes);
    }

    public SuiViewSettings withMaxInstancesPerOwner(int maxInstancesPerOwner) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold,
                reapInterval, stateLocation, clientStateKey, maxClientStateBytes);
    }

    public SuiViewSettings withFullPageThreshold(double fullPageThreshold) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold,
                reapInterval, stateLocation, clientStateKey, maxClientStateBytes);
    }

    public SuiViewSettings withReapInterval(Duration reapInterval) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold,
                reapInterval, stateLocation, clientStateKey, maxClientStateBytes);
    }

    public SuiViewSettings withStateLocation(StateLocation stateLocation) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold,
                reapInterval, stateLocation, clientStateKey, maxClientStateBytes);
    }

    /**
     * The key that signs state handed to the client (HMAC-SHA256), at least
     * 32 bytes. Every node of a cluster needs the same one; a new key makes
     * every page in every browser start over.
     */
    public SuiViewSettings withClientStateKey(byte[] key) {
        Objects.requireNonNull(key, "key");
        if (key.length < 32) {
            throw new IllegalArgumentException("a client state key needs at least 32 bytes, got " + key.length);
        }
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold,
                reapInterval, stateLocation, new SecretKeySpec(key, "HmacSHA256"), maxClientStateBytes);
    }

    public SuiViewSettings withMaxClientStateBytes(int maxClientStateBytes) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold,
                reapInterval, stateLocation, clientStateKey, maxClientStateBytes);
    }

    /** Like the record's own, but never shows anything derived from the key. */
    @Override
    public String toString() {
        return "SuiViewSettings[eventBasePath=" + eventBasePath + ", instanceParam=" + instanceParam
                + ", idleTimeout=" + idleTimeout + ", maxInstancesPerOwner=" + maxInstancesPerOwner
                + ", fullPageThreshold=" + fullPageThreshold + ", reapInterval=" + reapInterval
                + ", stateLocation=" + stateLocation + ", clientStateKey=" + (clientStateKey == null ? "none" : "set")
                + ", maxClientStateBytes=" + maxClientStateBytes + "]";
    }
}
