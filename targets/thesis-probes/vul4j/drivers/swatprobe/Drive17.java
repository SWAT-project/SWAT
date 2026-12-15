package swatprobe;

import org.apache.http.client.utils.URIBuilder;

/** HTTPCLIENT-1803 (VUL4J-17): a path without a leading '/' is glued to the host. Oracle: the built
 *  URI string keeps the authority "somehost" (it is "http://somehost" or starts with "http://somehost/"). */
public class Drive17 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "/path"); } catch (AssertionError e) { /* reported by the marker */ }
    }

    public static void drive(String path) {
        String s = new URIBuilder().setScheme("http").setHost("somehost").setPath(path).toString();
        if (!(s.equals("http://somehost") || s.startsWith("http://somehost/"))) {
            System.out.println("SWAT-PROBE-VIOLATION authority changed: " + s); throw new AssertionError("SWAT-PROBE-VIOLATION");
        }
    }
}
