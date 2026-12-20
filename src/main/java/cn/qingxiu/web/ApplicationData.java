package cn.qingxiu.web;

import cn.qingxiu.service.CatalogService;
import jakarta.servlet.ServletContext;
import java.io.IOException;

final class ApplicationData {
    private static final String KEY=CatalogService.class.getName();
    private ApplicationData(){}
    static CatalogService catalog(ServletContext context) throws IOException {
        synchronized(context){
            if(context.getAttribute(KEY) instanceof CatalogService existing)return existing;
            CatalogService service=new CatalogService(
                context.getResourceAsStream("/assets/data/pattern-evidence.json"),
                context.getResourceAsStream("/assets/data/media-manifest.json"),
                context.getResourceAsStream("/assets/data/patterns.json"),
                context.getResourceAsStream("/assets/data/source-plates.json"));
            context.setAttribute(KEY,service);return service;
        }
    }
}
