import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.notification.Failure;

/** Runs single JUnit test methods (Class::method ...) and prints one D4J-RESULT line per test. */
public class D4JRunner {
    public static void main(String[] args) throws Throwable {
        int fails = 0;
        for (String t : args) {
            String[] p = t.split("::");
            Class<?> c = Class.forName(p[0], false, D4JRunner.class.getClassLoader());
            long t0 = System.nanoTime();
            Result res = new JUnitCore().run(Request.method(c, p[1]));
            long ms = (System.nanoTime() - t0) / 1_000_000;
            if (res.getRunCount() == 0) {
                System.out.println("D4J-RESULT " + t + " NORUN " + ms + "ms");
                fails++;
                continue;
            }
            if (res.wasSuccessful()) {
                System.out.println("D4J-RESULT " + t + " PASS " + ms + "ms");
            } else {
                fails++;
                Failure f = res.getFailures().get(0);
                Throwable e = f.getException();
                String msg = String.valueOf(e.getMessage()).split("\n")[0];
                if (msg.length() > 160) msg = msg.substring(0, 160);
                System.out.println("D4J-RESULT " + t + " FAIL " + ms + "ms " + e.getClass().getName() + ": " + msg);
                StackTraceElement[] st = e.getStackTrace();
                for (int i = 0; i < Math.min(st.length, 12); i++) System.out.println("D4J-TRACE \tat " + st[i]);
                Throwable cause = e.getCause();
                if (cause != null) System.out.println("D4J-TRACE caused by " + cause);
            }
        }
        System.out.flush();
        System.exit(fails > 0 ? 1 : 0);
    }
}
