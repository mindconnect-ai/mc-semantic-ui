package ai.mindconnect.sui.demo.statefulspring;

import ai.mindconnect.ui.model.UiLink;
import ai.mindconnect.ui.model.UiNode;
import ai.mindconnect.ui.model.UiStack;
import ai.mindconnect.ui.model.UiText;
import ai.mindconnect.ui.stateful.RouteParams;
import ai.mindconnect.ui.stateful.SuiRoute;
import ai.mindconnect.ui.stateful.SuiView;

/**
 * The start page at {@code /}: a stateful page like the others, with nothing
 * to keep — what the demo shows and where to go.
 */
@SuiRoute("/")
public class HomePage extends SuiView<HomePage.Model> {

    public static class Model {
    }

    @Override
    protected Model initialModel(RouteParams params) {
        return new Model();
    }

    @Override
    protected UiNode render(Model model) {
        title("Stateful Spring demo");
        return UiStack.of(
                UiText.of("Stateful views under Spring Boot"),
                UiText.of("Pages are Java classes with a model; the server renders them, applies the clicks "
                        + "and sends the browser only what changed. Changes made elsewhere reach open pages by push."),
                UiLink.of("customers", "/customers", "Customers — a table with an edit dialog, checked by Bean Validation"),
                UiLink.of("chat", "/chat", "Chat — follow a message from one browser to another"));
    }
}
