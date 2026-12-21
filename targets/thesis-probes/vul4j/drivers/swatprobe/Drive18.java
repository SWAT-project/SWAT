package swatprobe;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import javax.servlet.http.HttpServletRequest;
import net.sourceforge.stripes.mock.MockHttpServletRequest;
import org.apache.wiki.url.DefaultURLConstructor;

/** VUL4J-18 (CVE-2019-0225, CWE-22): DefaultURLConstructor.getForwardPage returns the request's path info,
 *  which WikiServlet.doGet forwards to unchecked (path traversal / arbitrary JSP). Input: the request's path info.
 *  Seed (rule S1): "/Wiki.jsp" (WikiServletTest#testDoGet). Oracle: SWAT sink check path at
 *  javax/servlet/http/HttpServletRequest.getRequestDispatcher. */
public class Drive18 {
    public static void main(String[] args) throws UnsupportedEncodingException {
        try { drive(args.length > 0 ? args[0] : "/Wiki.jsp"); }
        catch (AssertionError e) { /* reported by its line */ }
    }

    /** WikiServlet.doGet with the engine's values as constants (UTF-8, front page "Main"). */
    public static void drive(String pathInfo) throws UnsupportedEncodingException {
        MockHttpServletRequest req = new MockHttpServletRequest("/JSPWiki", "/wiki/x");
        req.setPathInfo(pathInfo);
        String pageName = DefaultURLConstructor.parsePageFromURL(req, "UTF-8");
        if (pageName == null) {
            pageName = "Main";
        }
        String jspPage = new DefaultURLConstructor().getForwardPage(req);
        // as WikiServlet.doGet, on its parameter's type (the sink list matches the owner the call names)
        HttpServletRequest hreq = req;
        hreq.getRequestDispatcher("/" + jspPage + "?page=" + URLEncoder.encode(pageName, "UTF-8") + "&" + req.getQueryString());
    }
}
