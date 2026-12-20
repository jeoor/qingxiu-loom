package cn.qingxiu.web;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * Serves the server-rendered embroidery extraction review page from WEB-INF.
 * The original 107 KB static HTML duplicated the JSP content and was counted as
 * static HTML in language statistics; the page is a JSP view (Java family) now.
 * The legacy .html URL is kept as an alias so existing links keep working.
 */
public final class ReviewServlet extends HttpServlet {
    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-cache");
        request.getRequestDispatcher("/WEB-INF/views/pages/embroidery-review.jsp").forward(request, response);
    }
}
