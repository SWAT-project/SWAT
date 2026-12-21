package swatprobe;

import java.net.URISyntaxException;
import org.apache.http.client.utils.URIBuilder;

/** VUL4J-17 (HTTPCLIENT-1803, CWE-20): URIBuilder.normalizePath does not prefix a path without a leading '/',
 *  so the path is glued to the host and can change the authority. Input: the path given to setPath.
 *  Seed (rule S1): "/path" (TestURIBuilder#testPathEncoding builds scheme + host + "/some path with blanks/").
 *  Oracle: SWAT sink check url at java/net/URI.<init>(String) in URIBuilder.build. */
public class Drive17Sinks {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "/path"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (URISyntaxException e) { /* rejected: no violation */ }
    }

    public static void drive(String path) throws URISyntaxException {
        new URIBuilder().setScheme("http").setHost("somehost").setPath(path).build();
    }
}
