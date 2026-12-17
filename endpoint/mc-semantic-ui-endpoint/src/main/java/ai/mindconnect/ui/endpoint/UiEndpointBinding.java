package ai.mindconnect.ui.endpoint;

/**
 * Connects one {@link UiEndpoint} class to the router. Written by the
 * annotation processor and listed under {@code META-INF/services}, so a host
 * that manages objects itself — Spring, CDI — can find every annotated class
 * with a {@link java.util.ServiceLoader} and bind its instances, without
 * scanning or reflection.
 *
 * @param <T> the annotated class
 */
public interface UiEndpointBinding<T> {

    /** The annotated class. */
    Class<T> type();

    /** The routes of {@code target}, ready for {@link UiRouter#add}. */
    UiEndpoints endpoints(T target);
}
