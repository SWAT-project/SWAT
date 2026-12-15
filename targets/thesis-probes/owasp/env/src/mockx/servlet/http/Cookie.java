package mockx.servlet.http;

public class Cookie {
    private final String name;
    private String value;
    private int maxAge = -1;
    private boolean secure;
    private boolean httpOnly;
    private String path;
    private String domain;

    public Cookie(String name, String value) { this.name = name; this.value = value; }
    public String getName() { return name; }
    public String getValue() { return value; }
    public void setValue(String v) { value = v; }
    public void setMaxAge(int a) { maxAge = a; }
    public int getMaxAge() { return maxAge; }
    public void setSecure(boolean s) { secure = s; }
    public boolean getSecure() { return secure; }
    public void setHttpOnly(boolean h) { httpOnly = h; }
    public boolean isHttpOnly() { return httpOnly; }
    public void setPath(String p) { path = p; }
    public String getPath() { return path; }
    public void setDomain(String d) { domain = d; }
    public String getDomain() { return domain; }
}
