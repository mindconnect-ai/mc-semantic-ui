package ai.mindconnect.sui.demo.quarkus;

import ai.mindconnect.ui.endpoint.UiAppShell;
import ai.mindconnect.ui.endpoint.UiResponse;
import ai.mindconnect.ui.ssr.SuiHtmlDocument;
import ai.mindconnect.ui.ssr.SuiServerRenderer;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

/**
 * What a browser gets for a page: the page rendered on the server, with the
 * bootstrap script that then takes it over as a SPA. Everything else that
 * asks, the event bus included, gets the page as JSON.
 */
@Singleton
public class DemoShell {

    @Produces
    @Singleton
    UiAppShell shell() {
        var document = new SuiHtmlDocument(new SuiServerRenderer());
        var options = new SuiHtmlDocument.Options(null, "/spa/bootstrap.js", null);
        return (request, page) -> UiResponse.html(document.render(page, options));
    }
}
