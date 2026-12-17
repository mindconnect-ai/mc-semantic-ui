package ai.mindconnect.ui.endpoint;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * State that lives as long as one user's session: per browser session on the
 * web, a single object in a rich client.
 */
public interface UiSession {

    /** The value kept under {@code key}; made by {@code create} the first time it is asked for. */
    <T> T get(String key, Supplier<T> create);

    /** The value kept under {@code key}, or null when there is none; makes nothing, the session included. */
    <T> T get(String key);

    void remove(String key);

    /** Keeps {@code value} under {@code key}, in place of what was there; a null value removes it. */
    void put(String key, Object value);

    /** A session held in memory: for a rich client, a test, or a host that has no session of its own. */
    static UiSession inMemory() {
        Map<String, Object> values = new ConcurrentHashMap<>();
        return new UiSession() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T get(String key, Supplier<T> create) {
                return (T) values.computeIfAbsent(key, k -> create.get());
            }

            @Override
            @SuppressWarnings("unchecked")
            public <T> T get(String key) {
                return (T) values.get(key);
            }

            @Override
            public void remove(String key) {
                values.remove(key);
            }

            @Override
            public void put(String key, Object value) {
                if (value == null) values.remove(key);
                else values.put(key, value);
            }
        };
    }
}
