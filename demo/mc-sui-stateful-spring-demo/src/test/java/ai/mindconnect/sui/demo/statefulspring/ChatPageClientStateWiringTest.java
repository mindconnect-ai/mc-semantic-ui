package ai.mindconnect.sui.demo.statefulspring;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * {@link ChatPageWiringTest} with the state in the client: every browser
 * carries its signed packet, and a push still answers with one appended item.
 * The key is made for this run only.
 */
class ChatPageClientStateWiringTest extends ChatPageWiringTest {

    @DynamicPropertySource
    static void stateInTheClient(DynamicPropertyRegistry properties) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        properties.add("demo.views.state-location", () -> "CLIENT");
        properties.add("demo.views.client-state-key", () -> Base64.getEncoder().encodeToString(key));
    }
}
