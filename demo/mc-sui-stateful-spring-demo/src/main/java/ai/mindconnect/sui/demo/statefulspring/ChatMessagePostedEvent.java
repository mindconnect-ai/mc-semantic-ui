package ai.mindconnect.sui.demo.statefulspring;

/**
 * Spring application event: a chat message was posted. The service announces
 * it without knowing the views; the configuration turns it into a push.
 */
public record ChatMessagePostedEvent(long messageId) {
}
