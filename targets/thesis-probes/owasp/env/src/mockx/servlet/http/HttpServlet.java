package mockx.servlet.http;

import java.io.IOException;
import mockx.servlet.ServletException;

public abstract class HttpServlet {
    public void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {}
    public void doPost(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {}
}
