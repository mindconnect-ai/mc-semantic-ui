package ai.mindconnect.ui.endpoint;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a class whose methods answer UI calls. Each method that carries
 * {@link UiGet}, {@link UiPost}, {@link UiPut} or {@link UiDelete} is one
 * route.
 *
 * <p>The annotation processor ({@code mc-semantic-ui-endpoint-processor})
 * reads the class at compile time and writes two classes. {@code AgentRoutes}
 * holds the routes as constants and a typed method per route that builds a
 * button's trigger; it does not refer to the annotated class.
 * {@code AgentBinding} holds the {@link UiRouter#handle} calls. Nothing is
 * looked up by reflection at run time.
 *
 * <pre>{@code
 * @UiEndpoint("/agents")
 * public class AgentEndpoints {
 *
 *     @UiGet("/{name}")
 *     Optional<UiPage> detail(String name) { ... }
 *
 *     @UiDelete("/{name}")
 *     UiPatch delete(String name) { ... }
 * }
 *
 * UiAction.danger("delete", "Delete").onClick(AgentRoutes.delete(agent.name()));
 * }</pre>
 *
 * <p>A method's parameters are filled by name and type: one named like a
 * {@code {value}} in the path gets that value ({@link UiPath} when it is
 * named differently); {@link UiQuery}, {@link UiRequestHeader} and {@link UiValue}
 * mark those that cannot be told by name; {@link UiRequest}, {@link UiSession},
 * {@code Principal}, {@code Locale} and {@link UiUploadedFile} are known by
 * their type ({@link UiUploaded} picks a form field); whatever is left — one at
 * most — is the body, and a call that sends none is refused unless
 * {@link UiBody} says it may be missing.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface UiEndpoint {

    /** The path every route of the class starts with. */
    String value() default "";

    /**
     * The package the routes class is written to; the annotated class's own
     * when empty. The routes class holds only addresses and triggers and does
     * not refer to the annotated class, so code that builds buttons can
     * depend on it without depending on the endpoints — in a layered
     * application, put it where the components may reach it.
     */
    String routes() default "";

    /**
     * What the two written classes are named after: {@code name = "Agent"}
     * gives {@code AgentRoutes} and {@code AgentBinding}. When empty it is the
     * annotated class's name without a trailing {@code Endpoints} or
     * {@code Endpoint}.
     */
    String name() default "";
}
