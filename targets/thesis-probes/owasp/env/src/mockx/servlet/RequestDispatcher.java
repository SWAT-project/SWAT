package mockx.servlet;

import java.io.IOException;
import mockx.servlet.http.HttpServletRequest;
import mockx.servlet.http.HttpServletResponse;

public class RequestDispatcher {
    public void forward(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {}
    public void include(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {}
}
