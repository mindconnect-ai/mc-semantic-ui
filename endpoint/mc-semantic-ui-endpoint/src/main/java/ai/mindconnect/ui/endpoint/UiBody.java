package ai.mindconnect.ui.endpoint;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The parameter that is read from what was sent — the JSON body or the fields
 * of a form. A class, a record or a {@code Map<String, Object>} that nothing
 * else claims is the body without this annotation; it is here to say that the
 * body may be missing.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface UiBody {

    /**
     * A call that sends nothing is refused as {@link UiResponse#invalid}.
     * With {@code false} the parameter is null then.
     */
    boolean required() default true;
}
