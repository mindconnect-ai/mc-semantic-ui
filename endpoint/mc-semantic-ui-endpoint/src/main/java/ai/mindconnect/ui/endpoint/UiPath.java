package ai.mindconnect.ui.endpoint;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A parameter that is read from the path under another name than its own:
 * {@code @UiPath("id") UUID agentId} for {@code /agents/{id}}. A parameter
 * named like the {@code {value}} needs no annotation.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface UiPath {

    /** The name of the {@code {value}} in the path. */
    String value();
}
