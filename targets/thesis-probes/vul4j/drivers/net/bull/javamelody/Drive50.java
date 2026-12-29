package net.bull.javamelody;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** VUL4J-50 (CVE-2013-4378, CWE-79): HtmlSessionInformationsReport writes a session's remote address
 *  (javamelody.remoteAddr, taken from X-Forwarded-For) into the sessions page without HTML encoding.
 *  Input: the remote address stored in the session. In the library's package because SessionInformations
 *  and HtmlSessionInformationsReport are package-private.
 *  Seed (rule S1): "localhost" (TestHtmlSessionInformationsReport#testSessionsInformations, SessionTestImpl(true)).
 *  Oracle: SWAT sink check html at java/io/PrintWriter.print, called by the driver with the rendered page
 *  as a monitoring servlet writes it to the response. */
public class Drive50 {
    public static void main(String[] args) throws IOException {
        try { drive(args.length > 0 ? args[0] : "localhost"); }
        catch (AssertionError e) { /* reported by its line */ }
    }

    public static void drive(String input) throws IOException {
        Session session = new Session();
        session.setAttribute(SessionInformations.SESSION_REMOTE_ADDR, input);
        List<SessionInformations> sessions = new ArrayList<SessionInformations>();
        sessions.add(new SessionInformations(session, false));
        StringWriter writer = new StringWriter();
        new HtmlSessionInformationsReport(sessions, writer).toHtml();
        new java.io.PrintWriter(new StringWriter()).print(writer.toString());
    }

    /** The attributes of the test's SessionTestImpl(true); a plain HttpSession, no servlet container. */
    static class Session implements javax.servlet.http.HttpSession {
        private final Map<String, Object> attributes = new LinkedHashMap<String, Object>();
        private static final long NOW = 1500000000000L; // fixed, so that every run renders the same page
        Session() {
            attributes.put(SessionInformations.SESSION_COUNTRY_KEY, "fr");
            attributes.put(SessionInformations.SESSION_REMOTE_ADDR, "localhost");
            attributes.put(SessionInformations.SESSION_REMOTE_USER, "admin");
            attributes.put("test", null);
        }
        public Object getAttribute(String name) { return attributes.get(name); }
        public Enumeration<String> getAttributeNames() { return Collections.enumeration(attributes.keySet()); }
        public void setAttribute(String name, Object value) { attributes.put(name, value); }
        public void removeAttribute(String name) { attributes.remove(name); }
        public long getCreationTime() { return NOW - 300000; }
        public String getId() { return "id session"; }
        public long getLastAccessedTime() { return NOW - 3; }
        public int getMaxInactiveInterval() { return 20 * 60; }
        public void setMaxInactiveInterval(int interval) { /* fixed */ }
        public javax.servlet.ServletContext getServletContext() { return null; }
        @Deprecated public javax.servlet.http.HttpSessionContext getSessionContext() { return null; }
        @Deprecated public Object getValue(String name) { return null; }
        @Deprecated public String[] getValueNames() { return null; }
        @Deprecated public void putValue(String name, Object value) { /* none */ }
        @Deprecated public void removeValue(String name) { /* none */ }
        public void invalidate() { /* none */ }
        public boolean isNew() { return false; }
    }
}
