package swatprobe;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.core.MediaType;
import org.jboss.resteasy.plugins.delegates.MediaTypeHeaderDelegate;

/** VUL4J-66 (CVE-2020-1695, CWE-20): MediaTypeHeaderDelegate accepts a line break in the type or subtype, and
 *  toString returns the cached original string, so a Content-Type header written from it is split (header
 *  injection). Input: a media type string without parameters, as a client or application supplies it.
 *  Seed (rule S2): "foo/barx". Oracle: SWAT sink check header at HttpServletResponse.setHeader. */
public class Drive66 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "foo/barx"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (IllegalArgumentException e) { /* rejected: no violation */ }
    }

    public static void drive(String value) {
        if (value.indexOf(';') >= 0) {
            return; // the PoV concerns the type/subtype only (no parameters)
        }
        MediaTypeHeaderDelegate delegate = new MediaTypeHeaderDelegate();
        MediaType mediaType = (MediaType) delegate.fromString(value);
        String header = delegate.toString(mediaType); // as the container does when it writes Content-Type
        HttpServletResponse response = response();
        response.setHeader("Content-Type", header);
    }

    /** A response that does nothing: a JDK proxy, typed as HttpServletResponse at the call site. */
    private static HttpServletResponse response() {
        return (HttpServletResponse) Proxy.newProxyInstance(Drive66.class.getClassLoader(),
                new Class<?>[] {HttpServletResponse.class}, new InvocationHandler() {
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        return null;
                    }
                });
    }
}
