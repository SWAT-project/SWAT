package mockx.servlet.http;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mockx.servlet.RequestDispatcher;
import org.sosy_lab.sv_benchmarks.Verifier;

/**
 * A request in which the attacker controls every value. The parameter, header and cookie named
 * after the test case ({@code key}) hold a nondeterministic value each; a second parameter and a
 * second header have a nondeterministic name and value (the tests that read names, through
 * getParameterNames or getHeaderNames, look for these). The query string is
 * {@code key=<nondet>}. Every value is created on first use, so a test only gets the inputs it
 * reads, and the same value on every read.
 */
public class HttpServletRequest {
    private final String key;
    private String paramValue, param2Name, param2Value;
    private String headerValue, header2Name, header2Value;
    private String cookieValue;
    private String queryValue;
    private final HttpSession session = new HttpSession();

    public HttpServletRequest(String key) { this.key = key; }

    private String paramValue() { if (paramValue == null) paramValue = Verifier.nondetString(); return paramValue; }
    private String param2Name() { if (param2Name == null) param2Name = Verifier.nondetString(); return param2Name; }
    private String param2Value() { if (param2Value == null) param2Value = Verifier.nondetString(); return param2Value; }
    private String headerValue() { if (headerValue == null) headerValue = Verifier.nondetString(); return headerValue; }
    private String header2Name() { if (header2Name == null) header2Name = Verifier.nondetString(); return header2Name; }
    private String header2Value() { if (header2Value == null) header2Value = Verifier.nondetString(); return header2Value; }

    public String getParameter(String name) {
        if (key.equals(name)) return paramValue();
        if (param2Name != null && param2Name.equals(name)) return param2Value();
        return null;
    }

    public String[] getParameterValues(String name) {
        String v = getParameter(name);
        return v == null ? null : new String[] {v};
    }

    public Enumeration<String> getParameterNames() {
        List<String> names = new ArrayList<String>();
        names.add(key);
        names.add(param2Name());
        return Collections.enumeration(names);
    }

    public Map<String, String[]> getParameterMap() {
        Map<String, String[]> map = new HashMap<String, String[]>();
        map.put(key, new String[] {paramValue()});
        return map;
    }

    public String getHeader(String name) {
        if (key.equals(name)) return headerValue();
        if (header2Name != null && header2Name.equals(name)) return header2Value();
        return null;
    }

    public Enumeration<String> getHeaders(String name) {
        List<String> values = new ArrayList<String>();
        String v = getHeader(name);
        if (v != null) values.add(v);
        return Collections.enumeration(values);
    }

    public Enumeration<String> getHeaderNames() {
        List<String> names = new ArrayList<String>();
        names.add(header2Name());
        names.add(key);
        return Collections.enumeration(names);
    }

    public Cookie[] getCookies() {
        if (cookieValue == null) cookieValue = Verifier.nondetString();
        return new Cookie[] {new Cookie(key, cookieValue)};
    }

    public String getQueryString() {
        if (queryValue == null) queryValue = Verifier.nondetString();
        return key + "=" + queryValue;
    }

    public String getRequestURI() { return "/benchmark/" + key; }
    public StringBuffer getRequestURL() { return new StringBuffer("https://localhost:8443/benchmark/" + key); }
    public RequestDispatcher getRequestDispatcher(String path) { return new RequestDispatcher(); }
    public HttpSession getSession() { return session; }
    public HttpSession getSession(boolean create) { return session; }
    public String getMethod() { return "POST"; }
    public String getContextPath() { return "/benchmark"; }
    public String getCharacterEncoding() { return "UTF-8"; }
    public void setCharacterEncoding(String e) {}
}
