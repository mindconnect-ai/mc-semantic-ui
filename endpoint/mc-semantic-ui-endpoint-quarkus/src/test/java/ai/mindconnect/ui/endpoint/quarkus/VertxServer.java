package ai.mindconnect.ui.endpoint.quarkus;

import ai.mindconnect.ui.endpoint.UiRouter;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServer;
import io.vertx.ext.web.Router;

import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

/** A Vert.x HTTP server on a free port with one {@link UiVertxMount} on its router: the adapter without Quarkus around it. */
final class VertxServer implements AutoCloseable {

    private final Vertx vertx = Vertx.vertx();
    private final HttpServer server;
    private final UiVertxMount mount;

    private VertxServer(UiRouter router, UnaryOperator<UiVertxMount.Builder> setup) throws Exception {
        Router http = Router.router(vertx);
        this.mount = setup.apply(UiVertxMount.of(router)).mount(http);
        // What the host answers itself: reached only where no route of the mount matches.
        http.get("/host").handler(context -> context.response().end("the host's own"));
        this.server = vertx.createHttpServer().requestHandler(http).listen(0, "127.0.0.1")
                .toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    static VertxServer start(UiRouter router) throws Exception {
        return new VertxServer(router, UnaryOperator.identity());
    }

    static VertxServer start(UiRouter router, UnaryOperator<UiVertxMount.Builder> setup) throws Exception {
        return new VertxServer(router, setup);
    }

    int port() {
        return server.actualPort();
    }

    int sessions() {
        return mount.sessions();
    }

    @Override
    public void close() {
        try {
            vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
