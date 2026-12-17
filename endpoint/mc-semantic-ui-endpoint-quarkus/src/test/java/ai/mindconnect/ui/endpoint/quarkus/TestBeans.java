package ai.mindconnect.ui.endpoint.quarkus;

import ai.mindconnect.ui.endpoint.UiEndpoints;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.endpoint.UiRoute;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

/** What an application declares: routes, what its host knows of a request, and what it binds to the thread. */
@Singleton
public class TestBeans {

    static final ThreadLocal<String> TENANT = new ThreadLocal<>();

    @Produces
    @Singleton
    UiEndpoints endpoints() {
        return router -> router.handle(UiRoute.get("/who"), request -> UiResponse.text(
                request.value("caller", String.class) + " in " + TENANT.get() + " on "
                        + (io.vertx.core.Context.isOnWorkerThread() ? "a worker" : "the event loop")));
    }

    @Produces
    @Singleton
    UiRequestCustomizer caller() {
        return (http, request) -> request.value("caller", http.request().getHeader("X-Caller"));
    }

    @Produces
    @Singleton
    UiCallInterceptor tenant() {
        return (http, call) -> {
            TENANT.set(http.request().getHeader("X-Tenant"));
            try {
                call.call();
            } finally {
                TENANT.remove();
            }
        };
    }
}
