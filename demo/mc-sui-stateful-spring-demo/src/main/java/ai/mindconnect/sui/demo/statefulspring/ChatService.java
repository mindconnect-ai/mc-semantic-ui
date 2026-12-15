package ai.mindconnect.sui.demo.statefulspring;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * The chat, in memory and bounded to its last {@link #KEPT} messages: an
 * ordinary Spring bean, safe to call from any thread. Every post is announced
 * as a {@link ChatMessagePostedEvent}, the same way {@link CustomerService}
 * announces a save, so open pages update without the service depending on the
 * view endpoint. {@link #postFromServerIn} posts from a background thread —
 * a change no click in any browser caused.
 */
@Service
public class ChatService {

    /** How many messages the chat keeps; older ones are dropped. */
    public static final int KEPT = 200;

    private final ApplicationEventPublisher events;
    private final Deque<ChatMessage> messages = new ArrayDeque<>();
    private long lastId;

    public ChatService(ApplicationEventPublisher events) {
        this.events = events;
    }

    public ChatMessage post(String author, String text) {
        ChatMessage message;
        synchronized (this) {
            message = new ChatMessage(++lastId, author, text, Instant.now());
            messages.addLast(message);
            while (messages.size() > KEPT) messages.removeFirst();
        }
        events.publishEvent(new ChatMessagePostedEvent(message.id()));
        return message;
    }

    /** The last {@code limit} messages with an id up to {@code upToId}, oldest first. */
    public synchronized List<ChatMessage> latest(long upToId, int limit) {
        List<ChatMessage> out = new ArrayList<>();
        for (var it = messages.descendingIterator(); it.hasNext() && out.size() < limit; ) {
            ChatMessage message = it.next();
            if (message.id() <= upToId) out.add(0, message);
        }
        return out;
    }

    /** The id of the newest message, 0 while there is none. */
    public synchronized long newestId() {
        return lastId;
    }

    /** Posts a message as "Server" after {@code delay}, from a virtual thread of its own. */
    public void postFromServerIn(Duration delay) {
        Thread.ofVirtual().name("chat-server-post").start(() -> {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            post("Server", "Posted by a background thread — no click in any browser.");
        });
    }
}
