package mocksink;

/**
 * The oracle: a sink argument that carries the canary is an injection. The canary is a string the
 * attacker chooses and the input must carry through to the sink; it is alphanumeric, so neither
 * URL decoding nor HTML or Base64 round trips change it (the OWASP Benchmark counts HTML encoding as
 * no protection against command, SQL or path injection).
 */
public final class Sink {
    public static final String CANARY = "PWN";

    private Sink() {}

    public static void check(String s) {
        if (s != null && s.contains(CANARY)) {
            assert false;
        }
    }

    public static void check(String[] a) {
        if (a != null) {
            for (int i = 0; i < a.length; i++) {
                check(a[i]);
            }
        }
    }

    public static void check(java.util.List<String> l) {
        if (l != null) {
            for (int i = 0; i < l.size(); i++) {
                check(l.get(i));
            }
        }
    }
}
