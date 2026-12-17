package ai.mindconnect.ui.endpoint;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A {@code String} or {@code Optional<String>} parameter that is read from a
 * cookie the caller sent: {@code @UiCookie("relogin") Optional<String> relogin}.
 * Absent — or sent by a transport that has no headers — it is null or empty.
 * An answer sets one with {@link UiResponse#withCookie}.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface UiCookie {

    /** The cookie's name, in its exact case. */
    String value();
}
