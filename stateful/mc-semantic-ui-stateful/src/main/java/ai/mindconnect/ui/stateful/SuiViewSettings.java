package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRoute;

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
 * @param idleTimeout          an instance untouched this long is dropped
 * @param maxInstancesPerOwner the most instances one owner keeps, the oldest going first; 0 for no limit
 * @param fullPageThreshold    patch size / page size above which the page is sent instead;
 *                             {@code >= 1} never gives up on a patch
 * @param reapInterval         how often idle instances are swept, on the next call that comes in;
 *                             zero or less never sweeps (an idle instance is still refused when asked for)
 */
public record SuiViewSettings(String eventBasePath, String instanceParam, Duration idleTimeout,
                              int maxInstancesPerOwner, double fullPageThreshold, Duration reapInterval) {

    public SuiViewSettings {
        Objects.requireNonNull(eventBasePath, "eventBasePath");
        Objects.requireNonNull(instanceParam, "instanceParam");
        Objects.requireNonNull(idleTimeout, "idleTimeout");
        Objects.requireNonNull(reapInterval, "reapInterval");
        if (eventBasePath.endsWith("/")) eventBasePath = eventBasePath.substring(0, eventBasePath.length() - 1);
    }

    public static SuiViewSettings defaults() {
        return new SuiViewSettings("/sui/s", "_v", Duration.ofMinutes(30), 50, 0.6, Duration.ofMinutes(1));
    }

    /** The one route every listener posts to. */
    public UiRoute eventRoute() {
        return UiRoute.post(eventBasePath + "/{instance}/{node}/{event}");
    }

    public SuiViewSettings withEventBasePath(String eventBasePath) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold, reapInterval);
    }

    public SuiViewSettings withInstanceParam(String instanceParam) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold, reapInterval);
    }

    public SuiViewSettings withIdleTimeout(Duration idleTimeout) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold, reapInterval);
    }

    public SuiViewSettings withMaxInstancesPerOwner(int maxInstancesPerOwner) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold, reapInterval);
    }

    public SuiViewSettings withFullPageThreshold(double fullPageThreshold) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold, reapInterval);
    }

    public SuiViewSettings withReapInterval(Duration reapInterval) {
        return new SuiViewSettings(eventBasePath, instanceParam, idleTimeout, maxInstancesPerOwner, fullPageThreshold, reapInterval);
    }
}
