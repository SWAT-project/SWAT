package mockx.servlet;

public class ServletException extends Exception {
    public ServletException() {}
    public ServletException(String m) { super(m); }
    public ServletException(Throwable t) { super(t); }
    public ServletException(String m, Throwable t) { super(m, t); }
}
