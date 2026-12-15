package ai.mindconnect.ui.endpoint.quarkus;

import jakarta.enterprise.context.ApplicationScoped;

/** Stands for a class annotated {@code @UiEndpoint}: a bean nothing injects, reached through its binding alone. */
@ApplicationScoped
public class Greeting {

    String greet(String name) {
        return "hello " + name;
    }
}
