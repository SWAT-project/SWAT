import com.google.json.JsonSanitizer;
import java.util.*;

public class Enum {
    static String alpha;
    static int found = 0;
    static Map<String,String> firsts = new LinkedHashMap<>();
    static void check(String in) {
        String out;
        try {
            out = JsonSanitizer.sanitize(in, 10);
        } catch (ArrayIndexOutOfBoundsException e) {
            return;
        } catch (RuntimeException e) {
            firsts.putIfAbsent("exc:" + e.getClass().getSimpleName(), in);
            return;
        }
        if (out.contains("</script")) firsts.putIfAbsent("deny:</script", in);
        if (out.contains("]]>")) firsts.putIfAbsent("deny:]]>", in);
        if (out.contains("<script")) firsts.putIfAbsent("deny:<script", in);
        if (out.contains("<!--")) firsts.putIfAbsent("deny:<!--", in);
        try {
            if (!JsonSanitizer.sanitize(out).equals(out)) firsts.putIfAbsent("idem", in);
        } catch (RuntimeException e) { firsts.putIfAbsent("idem-exc:" + e.getClass().getSimpleName(), in); }
    }
    static void rec(char[] buf, int pos, int len) {
        if (pos == len) { check(new String(buf, 0, len)); return; }
        for (int i = 0; i < alpha.length(); i++) { buf[pos] = alpha.charAt(i); rec(buf, pos + 1, len); }
    }
    public static void main(String[] a) {
        alpha = a[0];
        int max = Integer.parseInt(a[1]);
        char[] buf = new char[max];
        for (int l = 0; l <= max; l++) {
            rec(buf, 0, l);
            System.out.println("len " + l + ": " + firsts);
        }
        // random longer
        Random r = new Random(1);
        String big = a.length > 2 ? a[2] : alpha;
        for (int k = 0; k < 2000000; k++) {
            int l = 1 + r.nextInt(12);
            char[] b = new char[l];
            for (int i = 0; i < l; i++) b[i] = big.charAt(r.nextInt(big.length()));
            check(new String(b));
        }
        System.out.println("random: " + firsts);
    }
}
