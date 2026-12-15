package mockx.servlet.http;

public class HttpSession {
    private final java.util.HashMap<String, Object> attributes = new java.util.HashMap<String, Object>();
    public Object getAttribute(String n) { return attributes.get(n); }
    public void setAttribute(String n, Object v) { attributes.put(n, v); }
    public Object getValue(String n) { return attributes.get(n); }
    public void putValue(String n, Object v) { attributes.put(n, v); }
}
