package ai.mindconnect.ui.stateful;

import ai.mindconnect.ui.endpoint.UiRequest;
import ai.mindconnect.ui.model.UiTrigger;

/**
 * What a view instance knows about where it lives: its id, its route, the
 * call being answered and how to spell a trigger that reaches the generic
 * event endpoint. Created by the engine, attached to the view before every
 * render.
 */
public final class ViewContext {

    private final String instanceId;
    private final String route;
    private final String address;
    private final SuiViewSettings settings;
    private final String principal;
    private final UiRequest request;

    /** An instance the server keeps, addressed by its id in {@link SuiViewSettings#instanceParam()}. */
    public ViewContext(String instanceId, String route, SuiViewSettings settings, String principal, UiRequest request) {
        this(instanceId, route, route + "?" + settings.instanceParam() + "=" + instanceId, settings, principal, request);
    }

    public ViewContext(String instanceId, String route, String address, SuiViewSettings settings,
                       String principal, UiRequest request) {
        this.instanceId = instanceId;
        this.route = route;
        this.address = address;
        this.settings = settings;
        this.principal = principal;
        this.request = request;
    }

    public String instanceId() {
        return instanceId;
    }

    public String route() {
        return route;
    }

    /** Name of the authenticated user, or {@code null}. */
    public String principal() {
        return principal;
    }

    /**
     * The call being answered, for what the host knows beyond the user's
     * name — a cookie, the locale, a value it put in; {@code null} when the
     * engine is driven without one.
     */
    public UiRequest request() {
        return request;
    }

    /**
     * The address of this instance: the route plus the instance parameter
     * when the server keeps the state, the route and the query it was opened
     * with when the client does.
     */
    public String instanceUrl() {
        return address;
    }

    /**
     * The URL an event on {@code nodeId} posts to. Row actions keep the core's
     * {@code {id}} placeholder in the query, which both renderers substitute
     * per row.
     */
    public String eventUrl(String nodeId, String event, boolean rowScoped) {
        String url = settings.eventRoute().url(instanceId, nodeId, event);
        return rowScoped ? url + "?row={id}" : url;
    }

    /** A plain {@code APPLY_RESPONSE} POST to {@link #eventUrl}: the core client needs nothing new. */
    public UiTrigger eventTrigger(String nodeId, String event, boolean rowScoped, String payloadNodeId) {
        return UiTrigger.api("POST", eventUrl(nodeId, event, rowScoped), payloadNodeId);
    }

    /** Same address, but as the core's {@code UPLOAD} behaviour. */
    public UiTrigger uploadTrigger(String nodeId, String event) {
        return UiTrigger.upload("POST", eventUrl(nodeId, event, false));
    }
}
