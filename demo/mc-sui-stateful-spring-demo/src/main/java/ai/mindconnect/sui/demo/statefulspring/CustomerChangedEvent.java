package ai.mindconnect.sui.demo.statefulspring;

/**
 * Spring application event: a customer was saved. The service announces it
 * without knowing the views; the configuration turns it into a push.
 */
public record CustomerChangedEvent(String customerId) {
}
