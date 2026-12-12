package ai.mindconnect.ui.endpoint;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A method of a {@link UiEndpoint} class that answers DELETE calls. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface UiDelete {

    /**
     * The path below the class's; {@code {name}} marks a value. More than one
     * path answers the same call at each of them, all with the same values;
     * the generated routes class names the first.
     */
    String[] value() default "";

    /** The answer is a stream of events. */
    boolean stream() default false;

    /** The answer is a file to save. */
    boolean download() default false;
}
