package retrofit2;

import java.lang.reflect.Field;
import okhttp3.HttpUrl;

/** CVE-2018-1000850 (VUL4J-76): a @Path value "." or ".." is put into the relative URL unencoded, and
 *  okhttp resolves it as a dot segment (path traversal). Sink check: the relative URL handed to okhttp
 *  has a path segment "." or "..". */
public class Drive76 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "ping"); } catch (AssertionError e) { /* reported by the marker */ }
        catch (IllegalArgumentException e) { /* rejected by the fixed version */ }
    }

    public static void drive(String value) {
        RequestBuilder rb = new RequestBuilder("GET", HttpUrl.get("http://example.com/"), "/foo/bar/{ping}/",
                null, null, false, false, false);
        rb.addPathParam("ping", value, false);
        String rel = relativeUrl(rb);
        int start = 0;
        for (int i = 0; i <= rel.length(); i++) {
            if (i == rel.length() || rel.charAt(i) == '/') {
                String seg = rel.substring(start, i);
                if (seg.equals(".") || seg.equals("..")) {
                    System.out.println("SWAT-PROBE-VIOLATION dot segment in relative URL: " + rel);
                    throw new AssertionError("SWAT-PROBE-VIOLATION");
                }
                start = i + 1;
            }
        }
    }

    static String relativeUrl(RequestBuilder rb) {
        try {
            Field f = RequestBuilder.class.getDeclaredField("relativeUrl");
            f.setAccessible(true);
            return (String) f.get(rb);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
