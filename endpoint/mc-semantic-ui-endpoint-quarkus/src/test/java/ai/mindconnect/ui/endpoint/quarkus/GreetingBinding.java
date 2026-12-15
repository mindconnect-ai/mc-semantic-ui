package ai.mindconnect.ui.endpoint.quarkus;

import ai.mindconnect.ui.endpoint.UiEndpointBinding;
import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;

/** What the annotation processor writes for an {@code @UiEndpoint} class, by hand. */
public final class GreetingBinding implements UiEndpointBinding<Greeting> {

    @Override
    public Class<Greeting> type() {
        return Greeting.class;
    }

    @Override
    public UiEndpoints endpoints(Greeting target) {
        return router -> router.handle(UiRoute.get("/greeting/{name}"),
                request -> UiResponse.text(target.greet(request.path("name"))));
    }
}
