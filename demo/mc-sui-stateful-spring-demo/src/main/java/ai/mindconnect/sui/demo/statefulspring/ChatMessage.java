package ai.mindconnect.sui.demo.statefulspring;

import java.time.Instant;

/** One message of the chat; {@code id} counts up from 1, so a later message has a larger one. */
public record ChatMessage(long id, String author, String text, Instant time) {
}
