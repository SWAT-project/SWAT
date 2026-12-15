package mockx.servlet.http;

import java.io.IOException;
import mockx.io.PrintWriter;

public class HttpServletResponse {
    private final PrintWriter writer = new PrintWriter();
    public void setContentType(String s) {}
    public void setCharacterEncoding(String s) {}
    public PrintWriter getWriter() throws IOException { return writer; }
    public void addCookie(Cookie c) {}
    public void setHeader(String n, String v) {}
    public void addHeader(String n, String v) {}
    public void sendRedirect(String s) throws IOException {}
    public void setStatus(int s) {}
}
