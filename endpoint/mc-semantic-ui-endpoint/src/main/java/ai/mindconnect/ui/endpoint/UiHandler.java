package ai.mindconnect.ui.endpoint;

/** What runs for one {@link UiRoute}: a request in, a response out. */
@FunctionalInterface
public interface UiHandler {

    UiResponse handle(UiRequest request) throws Exception;
}
