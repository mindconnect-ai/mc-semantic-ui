package ai.mindconnect.ui.endpoint;

import ai.mindconnect.ui.model.UiTrigger;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The address of one endpoint: a verb and a path template such as
 * {@code /agents/{name}/tools/{id}}.
 *
 * <p>A route is declared once, as a constant. The router answers it, and every
 * button that calls it builds its trigger from the same constant, so the two
 * cannot drift apart:
 *
 * <pre>{@code
 * public static final UiRoute DELETE = UiRoute.delete("/agents/{name}");
 *
 * UiAction.danger("delete", "Delete").onClick(DELETE.trigger(agent.name()));
 * }</pre>
 *
 * <p>A path and the same path with a trailing slash are one address: the
 * route keeps it without the slash ({@code /} alone stays), and
 * {@link #match} takes a request for {@code /agents/} as one for
 * {@code /agents}.
 *
 * @param method   HTTP verb in upper case
 * @param path     path template; {@code {name}} marks a value; a trailing slash is dropped
 * @param behavior what a client does with the answer: apply it, read it as a stream, save it as a file
 */
public record UiRoute(String method, String path, UiTrigger.Behavior behavior) {

    /**
     * Stands in for a value the CLIENT fills in: pass it where a table row
     * supplies its own id, and the url keeps the literal {@code {id}} that
     * {@link ai.mindconnect.ui.model.UiTable}'s row actions substitute per row.
     */
    public static final String ROW_ID = "{id}";

    public UiRoute {
        if (method == null || method.isBlank()) throw new IllegalArgumentException("A route needs a method");
        if (path == null || !path.startsWith("/")) {
            throw new IllegalArgumentException("A route's path starts with '/': " + path);
        }
        method = method.toUpperCase();
        path = withoutTrailingSlash(path);
        if (behavior == null) behavior = UiTrigger.Behavior.APPLY_RESPONSE;
    }

    public static UiRoute get(String path) {
        return new UiRoute("GET", path, null);
    }

    public static UiRoute post(String path) {
        return new UiRoute("POST", path, null);
    }

    public static UiRoute put(String path) {
        return new UiRoute("PUT", path, null);
    }

    public static UiRoute delete(String path) {
        return new UiRoute("DELETE", path, null);
    }

    /** This route, answered with a stream of events. */
    public UiRoute streaming() {
        return new UiRoute(method, path, UiTrigger.Behavior.STREAM);
    }

    /** This route, answered with a file to save. */
    public UiRoute download() {
        return new UiRoute(method, path, UiTrigger.Behavior.DOWNLOAD);
    }

    /** This route, called with the files of an upload field. */
    public UiRoute upload() {
        return new UiRoute(method, path, UiTrigger.Behavior.UPLOAD);
    }

    /** The names of the values in the path, in order. */
    public List<String> names() {
        var names = new ArrayList<String>();
        for (String segment : path.split("/")) {
            if (isValue(segment)) names.add(segment.substring(1, segment.length() - 1));
        }
        return names;
    }

    /** The url with the path values filled in, in the order they appear. */
    public String url(Object... pathValues) {
        return to(pathValues).url();
    }

    /** A trigger that calls this route. */
    public UiTrigger trigger(Object... pathValues) {
        return to(pathValues).trigger();
    }

    /** A trigger that calls this route and sends the values of the node {@code payloadNodeId} along. */
    public UiTrigger triggerFrom(String payloadNodeId, Object... pathValues) {
        return to(pathValues).payload(payloadNodeId).trigger();
    }

    /** This route with its path values filled in; add query values or a payload, then ask for the url or trigger. */
    public Target to(Object... pathValues) {
        var names = names();
        int given = pathValues == null ? 0 : pathValues.length;
        if (given != names.size()) {
            throw new IllegalArgumentException(method + " " + path + " takes " + names.size()
                    + " path value(s) " + names + ", got " + given);
        }
        var url = new StringBuilder();
        int next = 0;
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() && url.isEmpty()) continue;   // the leading slash
            url.append('/');
            if (!isValue(segment)) {
                url.append(segment);
                continue;
            }
            Object value = pathValues[next++];
            if (value == null) {
                throw new IllegalArgumentException(method + " " + path + ": path value '"
                        + segment.substring(1, segment.length() - 1) + "' is null");
            }
            url.append(ROW_ID.equals(value) ? ROW_ID : encodeSegment(value.toString()));
        }
        return new Target(this, url.isEmpty() ? "/" : url.toString());
    }

    /**
     * Whether {@code requestPath} is an address of this route; if so, its path
     * values by name, otherwise null. For transports that have no router of
     * their own.
     */
    public Map<String, String> match(String requestPath) {
        String[] pattern = path.split("/", -1);
        String[] actual = withoutTrailingSlash(requestPath).split("/", -1);
        if (pattern.length != actual.length) return null;
        var values = new LinkedHashMap<String, String>();
        for (int i = 0; i < pattern.length; i++) {
            if (isValue(pattern[i])) {
                if (actual[i].isEmpty()) return null;
                values.put(pattern[i].substring(1, pattern[i].length() - 1), decode(actual[i]));
            } else if (!pattern[i].equals(actual[i])) {
                return null;
            }
        }
        return values;
    }

    private static String withoutTrailingSlash(String path) {
        return path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    private static boolean isValue(String segment) {
        return segment.length() > 2 && segment.startsWith("{") && segment.endsWith("}");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** What a path segment may hold as it is besides letters and digits (RFC 3986, pchar). */
    private static final String SEGMENT = "-._~!$&'()*+,;=:@";

    /** Escapes a path value: a segment may keep ':' and '@', which a query value may not. */
    private static String encodeSegment(String value) {
        var out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            boolean plain = c < 128 && (Character.isLetterOrDigit(c) || SEGMENT.indexOf(c) >= 0);
            if (plain) out.append(c);
            else out.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                    .append(Character.toUpperCase(Character.forDigit(c & 0xF, 16)));
        }
        return out.toString();
    }

    private static String decode(String value) {
        try {
            // Not URLDecoder alone: in a path a '+' is a plus, not a space.
            return java.net.URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException notEscaped) {
            return value;
        }
    }

    /** A route with its path values in place. */
    public static final class Target {

        private final UiRoute route;
        private final StringBuilder url;
        private boolean hasQuery;
        private String payloadNodeId;

        private Target(UiRoute route, String url) {
            this.route = route;
            this.url = new StringBuilder(url);
        }

        /** Adds {@code ?name=value}; a null value adds nothing. */
        public Target query(String name, Object value) {
            if (value == null) return this;
            url.append(hasQuery ? '&' : '?').append(encode(name)).append('=')
                    .append(ROW_ID.equals(value) ? ROW_ID : encode(value.toString()));
            hasQuery = true;
            return this;
        }

        /** Sends the values of the node {@code nodeId} along, typically a form. */
        public Target payload(String nodeId) {
            this.payloadNodeId = nodeId;
            return this;
        }

        public String url() {
            return url.toString();
        }

        public UiTrigger trigger() {
            UiTrigger trigger = UiTrigger.api(route.method(), url(), payloadNodeId);
            trigger.setBehavior(route.behavior());
            return trigger;
        }
    }
}
