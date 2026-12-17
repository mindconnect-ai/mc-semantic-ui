package ai.mindconnect.ui.endpoint;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * One call to an endpoint, as the logic needs to see it: the values from the
 * path and the query, what was sent, who is asking. No web framework, and
 * headers and cookies only for the endpoint that asks for one by name — an
 * adapter builds it from whatever its host hands over, a test or a rich client
 * builds it directly:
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
    private final Map<String, List<String>> headers;
    private final Map<String, List<String>> fields;
    private final String json;
    private final ObjectMapper mapper;
    private final List<UiUploadedFile> uploads;
    private final Principal user;
    private final Map<String, Object> values;
    private final Locale locale;
    private final UiSession session;
    private final String tooLarge;
    private final String host;

    private UiRequest(Builder b) {
        this.route = b.route;
        this.path = Map.copyOf(b.path);
        this.query = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(b.query));
        this.headers = java.util.Collections.unmodifiableMap(b.headers);
        this.fields = b.fields == null ? null : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(b.fields));
        this.json = b.json;
        this.mapper = b.mapper == null ? MAPPER : b.mapper;
        this.uploads = List.copyOf(b.uploads);
        this.user = b.user;
        this.values = Map.copyOf(b.values);
        this.locale = b.locale == null ? Locale.getDefault() : b.locale;
        this.session = b.session == null ? UiSession.inMemory() : b.session;
        this.tooLarge = b.tooLarge;
        this.host = b.host;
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

    /**
     * A value from the path as a number, a {@code UUID} or an enum constant.
     * One that does not read as that is the caller's mistake:
     * {@link InvalidException}.
     */
    public <T> T path(String name, Class<T> type) {
        return convert(path(name), type, "Path value '" + name + "'");
    }

    /**
     * A value from the query string as text, a number, a boolean, a
     * {@code UUID} or an enum constant. Absent or empty it is null — zero or
     * false for a primitive type.
     */
    public <T> T query(String name, Class<T> type) {
        return convert(query(name), type, "Query value '" + name + "'");
    }

    /**
     * {@link #query(String, Class)}, with {@code fallback} read in the
     * value's place when it is absent or empty.
     */
    public <T> T query(String name, Class<T> type, String fallback) {
        String raw = query(name);
        return convert(raw == null || raw.isBlank() ? fallback : raw, type, "Query value '" + name + "'");
    }

    /**
     * {@link #query(String, Class)}, for an endpoint that cannot do without
     * the value: absent or empty is the caller's mistake.
     */
    public <T> T requireQuery(String name, Class<T> type) {
        String raw = query(name);
        if (raw == null || raw.isBlank()) throw new InvalidException("Query value '" + name + "' is missing", null);
        return convert(raw, type, "Query value '" + name + "'");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <T> T convert(String raw, Class<T> type, String what) {
        Object value;
        if (type == String.class) {
            value = raw;
        } else if (raw == null || raw.isBlank()) {
            value = type == int.class ? (Object) 0 : type == long.class ? (Object) 0L
                    : type == boolean.class ? (Object) false : null;
        } else {
            String text = raw.trim();
            try {
                if (type == int.class || type == Integer.class) value = Integer.valueOf(text);
                else if (type == long.class || type == Long.class) value = Long.valueOf(text);
                else if (type == boolean.class || type == Boolean.class) value = Boolean.valueOf(text);
                else if (type == java.util.UUID.class) value = java.util.UUID.fromString(text);
                else if (type.isEnum()) value = Enum.valueOf((Class) type, text);
                else throw new IllegalStateException(what + " cannot be read as " + type.getName());
            } catch (IllegalArgumentException e) {
                throw new InvalidException(what + " is not a " + type.getSimpleName() + ": " + text, e);
            }
        }
        return (T) value;
    }

    /** A value from the query string, or null. */
    public String query(String name) {
        return query(name, (String) null);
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
     * The whole query string, every name with all its values, in the order
     * sent: for an endpoint that passes on what it does not know by name — the
     * parameters a page was opened with.
     */
    public Map<String, List<String>> queries() {
        return query;
    }

    /**
     * A header of the call, by a name in any case, or null: when it was not
     * sent, or the transport has no headers.
     */
    public String header(String name) {
        List<String> all = headers.get(name);
        return all == null || all.isEmpty() ? null : all.get(0);
    }

    /**
     * A cookie the caller sent, by its exact name, or null: when it was not
     * sent, or the transport has no headers. Set one with
     * {@link UiResponse#withCookie}.
     */
    public String cookie(String name) {
        for (String header : headers.getOrDefault("Cookie", List.of())) {
            for (String pair : header.split(";")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && pair.substring(0, eq).strip().equals(name)) {
                    String value = pair.substring(eq + 1).strip();
                    return value.length() > 1 && value.startsWith("\"") && value.endsWith("\"")
                            ? value.substring(1, value.length() - 1) : value;
                }
            }
        }
        return null;
    }

    /**
     * The name of the host the caller addressed, as the caller sees it —
     * behind a proxy the outside name, where the transport is set up to trust
     * the proxy's forwarded headers —, without a port; null when the transport
     * does not know. For what differs by address: one installation serving
     * several brands.
     */
    public String host() {
        return host;
    }

    /**
     * Whether the caller would rather have a page as HTML than as JSON: a
     * browser loading the address, as opposed to a script fetching it. Decided
     * by the {@code Accept} header — of HTML and JSON, the one it names with
     * the higher weight, and of two equal ones the first; wildcards count for
     * neither. False without the header.
     */
    public boolean prefersHtml() {
        String accept = header("Accept");
        if (accept == null) return false;
        String[] entries = accept.split(",");
        double html = 0, json = 0;
        int htmlAt = -1, jsonAt = -1;
        for (int at = 0; at < entries.length; at++) {
            String[] parts = entries[at].split(";");
            String type = parts[0].strip().toLowerCase(Locale.ROOT);
            double weight = 1;
            for (int i = 1; i < parts.length; i++) {
                String parameter = parts[i].strip();
                if (!parameter.startsWith("q=")) continue;
                try {
                    weight = Double.parseDouble(parameter.substring(2));
                } catch (NumberFormatException unreadable) {
                    weight = 0;
                }
            }
            if (htmlAt < 0 && type.equals("text/html")) {
                html = weight;
                htmlAt = at;
            } else if (jsonAt < 0 && (type.equals("application/json") || type.endsWith("+json"))) {
                json = weight;
                jsonAt = at;
            }
        }
        if (html <= 0) return false;
        return html != json ? html > json : htmlAt < jsonAt;
    }

    /**
     * What was sent as flat name/value pairs — the same view whether the
     * client posted an HTML form or a JSON object. Empty when nothing was
     * sent. Of a form field that was sent more than once — a group of
     * checkboxes — this has the first value; {@link #fields} has them all.
     */
    public Map<String, String> form() {
        refuseWhatWasTooLarge();
        var flat = new LinkedHashMap<String, String>();
        if (fields != null) {
            fields.forEach((name, all) -> {
                if (!all.isEmpty()) flat.put(name, all.get(0));
            });
            return flat;
        }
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
        refuseWhatWasTooLarge();
        try {
            if (json != null && !json.isBlank()) return mapper.readValue(json, type);
            if (fields == null) return null;
            // A field sent once is a value, one sent several times a list — and where the
            // type wants a list, a single value is a list of one: one ticked checkbox.
            var sent = new LinkedHashMap<String, Object>();
            fields.forEach((name, all) -> {
                if (!all.isEmpty()) sent.put(name, all.size() == 1 ? all.get(0) : all);
            });
            return mapper.readerFor(type).with(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
                    .readValue((JsonNode) mapper.valueToTree(sent));
        } catch (Exception e) {
            throw new InvalidException("The request body is not a " + type.getSimpleName(), e);
        }
    }

    /** {@link #body}, for an endpoint that cannot do without one: nothing sent is the caller's mistake. */
    public <T> T requireBody(Class<T> type) {
        T body = body(type);
        if (body == null) throw new InvalidException("The request has no body", null);
        return body;
    }

    /** Every value a posted form has under {@code name}; empty when none. */
    public List<String> fields(String name) {
        refuseWhatWasTooLarge();
        return fields == null ? List.of() : fields.getOrDefault(name, List.of());
    }

    /** The files of an upload; empty when there are none. */
    public List<UiUploadedFile> uploads() {
        refuseWhatWasTooLarge();
        return uploads;
    }

    /** The files that came in the form field {@code field}; every file when {@code field} is null or empty. */
    public List<UiUploadedFile> uploads(String field) {
        if (field == null || field.isEmpty()) return uploads();
        refuseWhatWasTooLarge();
        return uploads.stream().filter(file -> field.equals(file.field())).toList();
    }

    /** {@link #uploads(String)}, for an endpoint that cannot do without a file: none is the caller's mistake. */
    public List<UiUploadedFile> requireUploads(String field) {
        List<UiUploadedFile> files = uploads(field);
        if (files.isEmpty()) {
            throw new InvalidException(field == null || field.isEmpty()
                    ? "The request has no file" : "The request has no file in '" + field + "'", null);
        }
        return files;
    }

    /** Who is signed in, or null. Signing in is the host's business; this only says who it was. */
    public Principal user() {
        return user;
    }

    /** A named value the host put in for this call (a tenant, a namespace), or null. */
    public <T> T value(String name, Class<T> type) {
        Object value = values.get(name);
        return type.cast(value instanceof Lazy lazy ? lazy.get() : value);
    }

    /**
     * The value the host put in under this type, or null: for what an
     * application passes to many endpoints — the caller, a tenant — without
     * agreeing on a name for it.
     */
    public <T> T value(Class<T> type) {
        return value(type.getName(), type);
    }

    public Locale locale() {
        return locale;
    }

    /** A host value that is worked out when it is first read, and once. */
    private static final class Lazy {
        private Supplier<?> supplier;
        private Object value;

        Lazy(Supplier<?> supplier) {
            this.supplier = supplier;
        }

        synchronized Object get() {
            if (supplier != null) {
                value = supplier.get();
                supplier = null;
            }
            return value;
        }
    }

    public UiSession session() {
        return session;
    }

    private void refuseWhatWasTooLarge() {
        if (tooLarge != null) throw new TooLargeException(tooLarge);
    }

    private JsonNode tree() {
        if (json == null || json.isBlank()) return null;
        try {
            return mapper.readTree(json);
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

    /**
     * What was sent is more than the host takes, and was not read: an upload
     * above the server's limit. Unless an {@link UiRouter#onError} mapping
     * says otherwise — a toast instead, say — the router answers it with
     * {@link UiResponse#tooLarge}.
     */
    public static final class TooLargeException extends RuntimeException {
        TooLargeException(String message) {
            super(message);
        }
    }

    /** Puts a request together; used by adapters, tests and rich clients. */
    public static final class Builder {

        private final UiRoute route;
        private final Map<String, String> path = new LinkedHashMap<>();
        private final Map<String, List<String>> query = new LinkedHashMap<>();
        private final Map<String, List<String>> headers = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private Map<String, List<String>> fields;
        private String json;
        private ObjectMapper mapper;
        private List<UiUploadedFile> uploads = List.of();
        private Principal user;
        private final Map<String, Object> values = new LinkedHashMap<>();
        private Locale locale;
        private UiSession session;
        private String tooLarge;
        private String host;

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

        /** A header of the call; the transports that have them pass them on. */
        public Builder header(String name, String... values) {
            headers.put(name, List.of(values));
            return this;
        }

        public Builder headers(Map<String, List<String>> values) {
            values.forEach((name, all) -> {
                if (name != null && all != null) headers.put(name, all.stream().filter(java.util.Objects::nonNull).toList());
            });
            return this;
        }

        /** A cookie the caller sent; added to the call's {@code Cookie} header. */
        public Builder cookie(String name, String value) {
            String pair = name + "=" + value;
            List<String> sent = headers.get("Cookie");
            headers.put("Cookie", List.of(sent == null || sent.isEmpty() ? pair : sent.get(0) + "; " + pair));
            return this;
        }

        /** The name of the host the caller addressed, as the caller sees it; a port after it is dropped. */
        public Builder host(String host) {
            this.host = withoutPort(host);
            return this;
        }

        private static String withoutPort(String host) {
            if (host == null || host.isBlank()) return null;
            String name = host.strip();
            if (name.startsWith("[")) {
                int end = name.indexOf(']');
                return end < 0 ? name : name.substring(0, end + 1);
            }
            int colon = name.indexOf(':');
            return colon < 0 || name.indexOf(':', colon + 1) >= 0 ? name : name.substring(0, colon);
        }

        /** The fields of a posted form. */
        public Builder form(Map<String, String> fields) {
            this.fields = new LinkedHashMap<>();
            fields.forEach((name, value) -> {
                if (value != null) this.fields.put(name, List.of(value));
            });
            return this;
        }

        /** The fields of a posted form, each with every value it was sent with. */
        public Builder fields(Map<String, List<String>> fields) {
            this.fields = new LinkedHashMap<>();
            fields.forEach((name, all) -> this.fields.put(name,
                    all.stream().filter(java.util.Objects::nonNull).toList()));
            return this;
        }

        /**
         * Reads bodies with the host's {@code ObjectMapper} instead of the
         * framework's own, so that records are read with the modules and
         * settings the rest of the application uses.
         */
        public Builder mapper(ObjectMapper mapper) {
            this.mapper = mapper;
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

        /**
         * A named value that is worked out only when a handler reads it, and
         * then once. For what is costly or may refuse: resolving the caller
         * can fail a signed-out call, which must not happen on a route that
         * never asks who is calling. What the supplier throws reaches the
         * handler's caller like any exception of the handler.
         */
        public Builder value(String name, Supplier<?> supplier) {
            if (supplier != null) values.put(name, new Lazy(supplier));
            return this;
        }

        /** A value found by its type, {@link UiRequest#value(Class)}; worked out when first read. */
        public <T> Builder value(Class<T> type, Supplier<? extends T> supplier) {
            return value(type.getName(), supplier);
        }

        public Builder locale(Locale locale) {
            this.locale = locale;
            return this;
        }

        public Builder session(UiSession session) {
            this.session = session;
            return this;
        }

        /**
         * What was sent was more than the host takes, and is not there to be
         * read: an endpoint that reads the body, the form or the uploads gets
         * a {@link TooLargeException} with {@code message}.
         */
        public Builder tooLarge(String message) {
            this.tooLarge = message == null ? "What was sent is too large" : message;
            return this;
        }

        public UiRequest build() {
            return new UiRequest(this);
        }
    }
}
