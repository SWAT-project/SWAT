import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.manipulation.Filter;
import org.junit.runner.notification.Failure;

/** Runs single JUnit 3/4 test methods: args are Class#method or Class (whole class). Exit 0 iff all pass. */
public class ProbeRunner {
    static String[] TESTS;
    static int run = 0, failed = 0, ignored = 0;

    public static void main(String[] args) throws Exception {
        TESTS = args;
        long t0 = System.nanoTime();
        window();
        System.out.println("PROBE-RESULT run=" + run + " failed=" + failed + " ignored=" + ignored
                + " ms=" + (System.nanoTime() - t0) / 1000000);
        System.out.flush();
        System.exit(failed > 0 ? 1 : (run == 0 ? 3 : 0));
    }

    /** The symbolic window of agent mode b: everything the tests run. */
    static void window() throws Exception {
        for (String spec : TESTS) {
            String cls = spec, m = null;
            int h = spec.indexOf('#');
            if (h >= 0) { cls = spec.substring(0, h); m = spec.substring(h + 1); }
            Class<?> c = Class.forName(cls, false, ProbeRunner.class.getClassLoader());
            Request req = Request.aClass(c);
            if (m != null) {
                final String want = m;
                req = req.filterWith(new Filter() {
                    public boolean shouldRun(Description d) {
                        if (d.isSuite()) { for (Description ch : d.getChildren()) if (shouldRun(ch)) return true; return false; }
                        String n = d.getMethodName();
                        if (n == null) return false;
                        return n.equals(want) || n.startsWith(want + "[") || (want.contains("[") && n.startsWith(want));
                    }
                    public String describe() { return "method " + want; }
                });
            }
            Result r = new JUnitCore().run(req);
            run += r.getRunCount(); failed += r.getFailureCount(); ignored += r.getIgnoreCount();
            for (Failure f : r.getFailures()) {
                System.out.println("PROBE-FAILURE " + f.getTestHeader() + " :: " + String.valueOf(f.getException()).replace('\n', ' '));
                StackTraceElement[] st = f.getException().getStackTrace();
                for (int i = 0; i < Math.min(6, st.length); i++) System.out.println("PROBE-FAILURE   at " + st[i]);
            }
        }
    }
}
