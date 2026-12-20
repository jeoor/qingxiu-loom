package cn.qingxiu.web;

import cn.qingxiu.config.AppConfig;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/** Bounds synchronous API work so expensive requests cannot consume every page-serving thread. */
public final class CapacityFilter implements Filter {
    private final Semaphore slots=new Semaphore(AppConfig.integer("API_MAX_CONCURRENT",48,4,128),true);
    @Override public void doFilter(ServletRequest request,ServletResponse response,FilterChain chain)throws IOException,ServletException{
        var req=(HttpServletRequest)request;var res=(HttpServletResponse)response;
        res.setHeader("X-Request-Id",UUID.randomUUID().toString());
        if("/health".equals(req.getPathInfo())){chain.doFilter(request,response);return;}
        if(!slots.tryAcquire()){
            res.setStatus(503);res.setHeader("Retry-After","2");res.setContentType("application/json;charset=UTF-8");
            res.getWriter().write("{\"code\":\"SERVER_BUSY\",\"error\":\"当前访问较多，请稍后重试。你的本机草稿已保留。\"}");return;
        }
        try{chain.doFilter(request,response);}finally{slots.release();}
    }
}
