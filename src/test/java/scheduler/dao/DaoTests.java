package scheduler.dao;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Package-local checks for DAO internals without widening production visibility. */
public final class DaoTests {
    private static int checks;

    private DaoTests() { }

    public static int runPasswordHashingChecks() throws Exception {
        char[] password = "correct horse battery".toCharArray();
        String encoded = Dao.hashPassword(password);
        check(encoded.startsWith("pbkdf2$210000$"), "PBKDF2 hash format");
        check(Dao.verifyPassword("correct horse battery".toCharArray(), encoded), "correct PBKDF2 password accepted");
        check(!Dao.verifyPassword("wrong password".toCharArray(), encoded), "wrong PBKDF2 password rejected");
        String legacySalt = "legacy-salt";
        byte[] oldHash = MessageDigest.getInstance("SHA-256").digest((legacySalt + "oldpass").getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte value : oldHash) hex.append(String.format("%02x", value));
        check(Dao.verifyPassword("oldpass".toCharArray(), legacySalt + ":" + hex), "legacy hash remains verifiable for migration");
        return checks;
    }

    public static int runOwnershipSqlCheck() {
        check(Dao.ownershipSqlIsScoped(), "task and schedule persistence SQL includes owner scoping");
        return 1;
    }

    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError("Failed: " + label);
    }
}
