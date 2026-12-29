package org.springframework.web.servlet;

import java.io.IOException;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;

import org.springframework.mock.web.test.MockHttpServletRequest;
import org.springframework.mock.web.test.MockHttpServletResponse;
import org.springframework.mock.web.test.MockServletConfig;

/** VUL4J-69 (CVE-2016-9878, CWE-22): ResourceServlet.doInclude checks the resource URL against allowedResources
 *  without normalizing it, so "/resources/../x" passes "/resources/**" and is included (path traversal).
 *  Input: the resource URL (the PoV's request parameter "resource").
 *  Seed (rule S2): "/resources/ab/WEB-INF/web.xml". Oracle: SWAT sink check path at
 *  javax/servlet/http/HttpServletRequest.getRequestDispatcher in ResourceServlet.doInclude. */
public class Drive69 {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "/resources/ab/WEB-INF/web.xml"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (ServletException e) { /* rejected: does not match the allowed pattern */ }
        catch (IOException e) { /* rejected: include failed */ }
    }

    public static void drive(final String resource) throws ServletException, IOException {
        ResourceServlet servlet = new ResourceServlet() {
            @Override
            protected String determineResourceUrl(HttpServletRequest request) {
                return resource; // the default reads request.getParameter("resource"), as the PoV sets it
            }
        };
        servlet.setAllowedResources("/resources/**");
        servlet.init(new MockServletConfig());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        MockHttpServletResponse response = new MockHttpServletResponse();
        servlet.doGet(request, response);
    }
}
