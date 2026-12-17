package ai.mindconnect.ui.stateful;

/**
 * How an instance's owner is spelled: the principal's name when there is
 * one, else a marker built from a token kept in the session, so anonymous
 * users still cannot reach each other's instances.
 */
public final class Owners {

    public static final String SESSION_PREFIX = "session:";

    private Owners() {
    }

    public static String of(String principalName, String sessionToken) {
        if (principalName != null && !principalName.isBlank()) return principalName;
        if (sessionToken == null || sessionToken.isBlank()) {
            throw new IllegalArgumentException("an anonymous owner needs a session token");
        }
        return SESSION_PREFIX + sessionToken;
    }
}
