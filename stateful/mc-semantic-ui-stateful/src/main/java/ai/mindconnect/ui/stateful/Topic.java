package ai.mindconnect.ui.stateful;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Something in the application that pages show and others change — declared
 * once as a constant, {@code static final Topic CUSTOMERS = Topic.of("customers")},
 * listened to by a page or component with {@code on(CUSTOMERS, () -> …)} in its render and
 * announced from anywhere with {@code views.publish(CUSTOMERS)}. It carries no
 * data: whoever listens loads what it shows anew. Its name is matched exactly
 * and travels in the push trigger's address, so it is letters, digits and
 * {@code _ . : -}.
 */
public record Topic(String name) {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.:-]+");

    public Topic {
        Objects.requireNonNull(name, "name");
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("a topic name is letters, digits and _ . : - — not \"" + name + "\"");
        }
    }

    public static Topic of(String name) {
        return new Topic(name);
    }

    @Override
    public String toString() {
        return name;
    }
}
