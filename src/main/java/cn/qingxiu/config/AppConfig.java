package cn.qingxiu.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

public final class AppConfig {
    private static final Properties LOCAL = new Properties();
    static {
        Path file = Path.of("config/local.properties");
        if (Files.exists(file)) {
            try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { LOCAL.load(reader); }
            catch (Exception e) { throw new IllegalStateException("Cannot read config/local.properties", e); }
        }
    }
    private AppConfig() {}
    public static String get(String name, String fallback) {
        String value = System.getenv(name);
        return value != null ? value : LOCAL.getProperty(name, fallback);
    }
    public static boolean databaseEnabled() { return !get("DB_URL", "").isBlank(); }
    public static int integer(String name,int fallback,int minimum,int maximum) {
        try { int value=Integer.parseInt(get(name,Integer.toString(fallback)));if(value<minimum||value>maximum)throw new NumberFormatException();return value; }
        catch(NumberFormatException error){throw new IllegalStateException(name+" must be between "+minimum+" and "+maximum);}
    }
}
