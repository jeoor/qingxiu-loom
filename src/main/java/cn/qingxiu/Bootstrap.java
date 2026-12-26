package cn.qingxiu;

import cn.qingxiu.config.AppConfig;
import org.apache.catalina.startup.Tomcat;
import java.nio.file.Path;
import java.nio.file.Files;

public final class Bootstrap {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(AppConfig.get("PORT", "8080"));
        Files.createDirectories(Path.of(".runtime/tomcat"));
        Tomcat server = new Tomcat();
        server.setBaseDir(Path.of(".runtime/tomcat").toAbsolutePath().toString());
        server.setPort(port);
        server.setHostname("localhost");
        server.getConnector().setProperty("address", "127.0.0.1");
        server.getConnector().setProperty("maxThreads",Integer.toString(AppConfig.integer("HTTP_MAX_THREADS",64,16,256)));
        server.getConnector().setProperty("maxConnections",Integer.toString(AppConfig.integer("HTTP_MAX_CONNECTIONS",256,32,2048)));
        server.getConnector().setProperty("acceptCount",Integer.toString(AppConfig.integer("HTTP_ACCEPT_COUNT",64,8,512)));
        server.getConnector().setProperty("connectionTimeout","10000");
        server.getConnector().setProperty("keepAliveTimeout","5000");
        server.getConnector().setProperty("maxKeepAliveRequests","100");
        server.getConnector().setProperty("compression","on");
        Path webapp = Path.of(AppConfig.get("QINGXIU_WEBAPP", "src/main/webapp")).toAbsolutePath().normalize();
        if (!Files.isDirectory(webapp)) {
            throw new IllegalStateException("Webapp directory not found: " + webapp + " (set QINGXIU_WEBAPP for a packaged runtime)");
        }
        var context = server.addWebapp("", webapp.toString());
        context.setParentClassLoader(Bootstrap.class.getClassLoader());
        context.setUseHttpOnly(true);
        server.start();
        if (!server.getConnector().getState().isAvailable()) {
            server.stop(); server.destroy();
            throw new IllegalStateException("Tomcat could not bind the configured port.");
        }
        System.out.println("\nQingxiu DNA Lab: http://localhost:" + port + "/\n");
        server.getServer().await();
    }
}
