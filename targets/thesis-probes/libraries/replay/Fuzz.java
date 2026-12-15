import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import java.lang.reflect.Method;
import java.util.*;

/** java Fuzz <HarnessClass> <bound> <iterations> <alphabet>: runs the harness on random data. */
public class Fuzz {
    public static void main(String[] a) throws Exception {
        Method m = Class.forName(a[0]).getMethod("fuzzerTestOneInput", FuzzedDataProvider.class);
        int bound = Integer.parseInt(a[1]);
        long iters = Long.parseLong(a[2]);
        FuzzedDataProvider.ALPHA = a.length > 3 ? a[3] : "";
        Map<String, String> found = new LinkedHashMap<>();
        for (long i = 0; i < iters; i++) {
            FuzzedDataProvider.LOG.setLength(0);
            try {
                m.invoke(null, new FuzzedDataProvider(bound));
            } catch (java.lang.reflect.InvocationTargetException e) {
                Throwable t = e.getCause();
                String k = t.getClass().getName() + (t instanceof AssertionError ? ":" + t.getMessage() : "");
                if (!found.containsKey(k)) {
                    found.put(k, FuzzedDataProvider.LOG.toString());
                    StackTraceElement[] st = t.getStackTrace();
                    System.out.println("FOUND " + k + " after " + i + " on " + FuzzedDataProvider.LOG + " at " + (st.length > 0 ? st[0] : ""));
                }
            }
        }
        System.out.println("done " + iters + ": " + found.keySet());
    }
}
