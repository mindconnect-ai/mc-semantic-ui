package ai.mindconnect.ui.endpoint;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A parameter that is read from the query string. Absent, it is null — or
 * zero or false for a primitive — unless it is {@link #required} or has a
 * {@link #fallback}.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface UiQuery {

    /** The name in the query string; the parameter's own name when empty. */
    String value() default "";

    /** A call without the value, or with an empty one, is refused as {@link UiResponse#invalid}. */
    boolean required() default false;

    /**
     * What the parameter gets when the value is absent or empty: none or one
     * text, read like a value from the query string. {@code fallback = ""}
     * makes an absent text the empty string instead of null.
     */
    String[] fallback() default {};
}
