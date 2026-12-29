package swatprobe;

/**
 * The driver-side oracles, one per vulnerability class whose property is not a sink check: a
 * validator that accepts what it must reject (CWE-20), an authentication that accepts a forged
 * credential (CWE-287/345/522), a resource amount beyond its bound (CWE-400/770), an encoder that
 * breaks its contract (CWE-116), a parser that crashes on untrusted input (CWE-248), an archive
 * entry extracted outside its directory (CWE-22 zip slip: the File is built before the fixes'
 * guard, so the path sink check at {@code new File} would fire on fixed versions too), and an
 * expression that runs a method the attacker named (CWE-917, where the input is meant to be a
 * property path, so SWAT's {@code el} sink check does not apply).
 * Injection into a sink (command, SQL, path, URL, HTML, header, expression) is SWAT's sink check
 * ({@code --sinks default}), not this class.
 *
 * <p>A violation prints {@code SWAT-PROBE-VIOLATION <class>: <detail>} (TargetDriver's
 * {@code --violation-marker}) and throws an AssertionError, so that the extractor sees an assertion
 * point. Plain Java (no string concatenation by invokedynamic: drivers are compiled with
 * {@code --release 8}).
 */
public final class Oracle {

    public static final String MARKER = "SWAT-PROBE-VIOLATION";

    private Oracle() {}

    /** CWE-20: a validator returned normally ({@code accepted}) for an input its contract rejects ({@code mustReject}). */
    public static void rejects(boolean accepted, boolean mustReject, String input) {
        if (accepted && mustReject) {
            violation("validation", "accepted ".concat(String.valueOf(input)));
        }
    }

    /** CWE-287/345/522: an authentication check succeeded although the credential does not match the stored one. */
    public static void authenticates(boolean accepted, boolean genuine, String credential) {
        if (accepted && !genuine) {
            violation("authentication", "accepted forged credential ".concat(String.valueOf(credential)));
        }
    }

    /** CWE-400/770: an amount the input determines exceeds its bound. */
    public static void bounded(long amount, long bound, String what) {
        if (amount > bound) {
            violation("resource", what.concat(" = ").concat(String.valueOf(amount)).concat(" > ").concat(String.valueOf(bound)));
        }
    }

    /** CWE-116: an encoder changed a character it was told to leave alone. */
    public static void keepsImmune(char c, boolean immune, String encoded) {
        if (immune && !(encoded != null && encoded.length() == 1 && encoded.charAt(0) == c)) {
            violation("encoding", "immune character encoded: ".concat(String.valueOf(encoded)));
        }
    }

    /** CWE-248 (denial of service by a crash): parsing untrusted input threw an unchecked exception. */
    public static void robust(RuntimeException e, String input) {
        violation("robustness", e.getClass().getName().concat(" on ").concat(String.valueOf(input)));
    }

    /**
     * CWE-22 (archive extraction, zip slip): an extraction of entry {@code name} into directory
     * {@code dest} returned normally ({@code accepted}), but the name, resolved lexically as
     * {@code new File(dest, name)} resolves it ('/' and '\' separate segments; {@code .} and
     * {@code ..} as a file system does), lands outside {@code dest} in a first segment that starts
     * with the canary {@code PWN}. Anchored on the canary so that a sibling directory whose name
     * starts with dest's ({@code ../destX}) is not counted: the attacker can always choose PWN.
     */
    public static void contained(boolean accepted, String name) {
        if (!accepted || name == null) {
            return;
        }
        int depth = 0; // segments below dest
        int start = 0, n = name.length();
        for (int i = 0; i <= n; i++) {
            if (i < n && name.charAt(i) != '/' && name.charAt(i) != '\\') {
                continue;
            }
            int len = i - start;
            if (len == 2 && name.charAt(start) == '.' && name.charAt(start + 1) == '.') {
                depth--;
            } else if (len > 0 && !(len == 1 && name.charAt(start) == '.')) {
                if (depth < 0 && name.startsWith("PWN", start)) {
                    violation("containment", "extracted outside the directory: ".concat(name));
                }
                if (depth >= 0) {
                    depth++;
                }
            }
            start = i + 1;
        }
    }

    /** CWE-917: called by a driver's gadget method, which only an evaluated expression can reach. */
    public static void gadget(String name) {
        violation("expression", "evaluation invoked ".concat(name));
    }

    static void violation(String cls, String detail) {
        String line = MARKER.concat(" ").concat(cls).concat(": ").concat(detail);
        System.out.println(line);
        System.out.flush();
        throw new AssertionError(line);
    }
}
