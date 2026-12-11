package ai.mindconnect.ui.endpoint;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One call to an endpoint, as the logic needs to see it: the values from the
 * path and the query, what was sent, who is asking. No headers, no cookies, no
 * web framework — an adapter builds it from whatever its host hands over, a
 * test or a rich client builds it directly:
 *
 * <pre>{@code
 * var request = UiRequest.of(AgentEndpoints.DELETE).path("name", "billing").build();
 * var response = router.dispatch(request);
 * }</pre>
 */
public final class UiRequest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final UiRoute route;
    private final Map<String, String> path;
    private final Map<String, List<String>> query;
    private final Map<String, String> form;
    private final String json;
    private final List<UiUploadedFile> uploads;
    private final Principal user;
    private final Map<String, Object> values;
    private final Locale locale;
    private final UiSession session;

    private UiRequest(Builder b) {
        this.route = b.route;
        this.path = Map.copyOf(b.path);
        this.query = Map.copyOf(b.query);
        this.form = b.form == null ? null : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(b.form));
        this.json = b.json;
        this.uploads = List.copyOf(b.uploads);
        this.user = b.user;
        this.values = Map.copyOf(b.values);
        this.locale = b.locale == null ? Locale.getDefault() : b.locale;
        this.session = b.session == null ? UiSession.inMemory() : b.session;
    }

    public static Builder of(UiRoute route) {
        return new Builder(route);
    }

    /** The route that was called. */
    public UiRoute route() {
        return route;
    }

    /** A value from the path, by the name it has in the route's template. */
    public String path(String name) {
        String value = path.get(name);
        if (value == null) {
            throw new InvalidException(route.method() + " " + route.path() + " has no path value '" + name + "'", null);
        }
        return value;
    }

    /** A value from the query string, or null. */
    public String query(String name) {
        return query(name, null);
    }

    public String query(String name, String fallback) {
        List<String> all = query.get(name);
        return all == null || all.isEmpty() || all.get(0) == null ? fallback : all.get(0);
    }

    /** A whole number from the query string; {@code fallback} when absent or not a number. */
    public int query(String name, int fallback) {
        try {
            return Integer.parseInt(query(name, "").trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Every value the query string has under {@code name}; empty when none. */
    public List<String> queries(String name) {
        return query.getOrDefault(name, List.of());
    }

    /**
     * What was sent as flat name/value pairs — the same view whether the
     * client posted an HTML form or a JSON object. Empty when nothing was sent.
     */
    public Map<String, String> form() {
        if (form != null) return form;
        var flat = new LinkedHashMap<String, String>();
        JsonNode tree = tree();
        if (tree != null && tree.isObject()) {
            tree.fields().forEachRemaining(field -> {
                JsonNode value = field.getValue();
                if (value.isNull()) return;
                flat.put(field.getKey(), value.isValueNode() ? value.asText() : value.toString());
            });
        }
        return flat;
    }

    /**
     * What was sent, read into {@code type} — from the JSON body if there is
     * one, from the form's fields otherwise. Null when nothing was sent.
     */
    public <T> T body(Class<T> type) {
        try {
            if (json != null && !json.isBlank()) return MAPPER.readValue(json, type);
            if (form != null) return MAPPER.convertValue(form, type);
            return null;
        } catch (Exception e) {
            throw new InvalidException("The request body is not a " + type.getSimpleName(), e);
        }
    }

    /** The files of an upload; empty when there are none. */
    public List<UiUploadedFile> uploads() {
        return uploads;
    }

    /** Who is signed in, or null. Signing in is the host's business; this only says who it was. */
    public Principal user() {
        return user;
    }

    /** A named value the host put in for this call (a tenant, a namespace), or null. */
    public <T> T value(String name, Class<T> type) {
        return type.cast(values.get(name));
    }

    public Locale locale() {
        return locale;
    }

    public UiSession session() {
        return session;
    }

    private JsonNode tree() {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new InvalidException("The request body is not JSON", e);
        }
    }

    /**
     * What was sent cannot be read as what the endpoint asked for. Unless an
     * {@link UiRouter#onError} mapping says otherwise, the router answers it
     * with {@link UiResponse#invalid}.
     */
    public static final class InvalidException extends IllegalArgumentException {
        InvalidException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Puts a request together; used by adapters, tests and rich clients. */
    public static final class Builder {

        private final UiRoute route;
        private final Map<String, String> path = new LinkedHashMap<>();
        private final Map<String, List<String>> query = new LinkedHashMap<>();
        private Map<String, String> form;
        private String json;
        private List<UiUploadedFile> uploads = List.of();
        private Principal user;
        private final Map<String, Object> values = new LinkedHashMap<>();
        private Locale locale;
        private UiSession session;

        private Builder(UiRoute route) {
            this.route = java.util.Objects.requireNonNull(route, "route");
        }

        public UiRoute route() {
            return route;
        }

        public Builder path(String name, Object value) {
            path.put(name, String.valueOf(value));
            return this;
        }

        public Builder path(Map<String, String> values) {
            path.putAll(values);
            return this;
        }

        public Builder query(String name, String... values) {
            query.put(name, List.of(values));
            return this;
        }

        public Builder query(Map<String, List<String>> values) {
            values.forEach((name, all) -> query.put(name, List.copyOf(all)));
            return this;
        }

        /** The fields of a posted form. */
        public Builder form(Map<String, String> fields) {
            this.form = fields;
            return this;
        }

        /** The JSON body, as text. */
        public Builder json(String json) {
            this.json = json;
            return this;
        }

        public Builder uploads(List<UiUploadedFile> uploads) {
            this.uploads = uploads;
            return this;
        }

        public Builder user(Principal user) {
            this.user = user;
            return this;
        }

        /** A named value for the logic to read with {@link UiRequest#value}; a null value is left out. */
        public Builder value(String name, Object value) {
            if (value != null) values.put(name, value);
            return this;
        }

        public Builder locale(Locale locale) {
            this.locale = locale;
            return this;
        }

        public Builder session(UiSession session) {
            this.session = session;
            return this;
        }

        public UiRequest build() {
            return new UiRequest(this);
        }
    }
}
