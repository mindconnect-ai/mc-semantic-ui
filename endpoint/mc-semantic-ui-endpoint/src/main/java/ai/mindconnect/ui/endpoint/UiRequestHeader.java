package ai.mindconnect.ui.endpoint;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A {@code String} or {@code Optional<String>} parameter that is read from a
 * header of the call: {@code @UiRequestHeader("If-None-Match") Optional<String> tag}.
 * Absent — or sent by a transport that has no headers — it is null or empty.
 * What the host knows about every call, such as who is calling, belongs in a
 * {@link UiValue} instead.
 *
 * <p>Not {@code @UiHeader}: that is the header of the UI model, and a class
 * that builds pages and answers calls imports both packages.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface UiRequestHeader {

    /** The header's name; its case does not matter. */
    String value();
}
