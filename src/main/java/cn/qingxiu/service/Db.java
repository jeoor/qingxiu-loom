package cn.qingxiu.service;

import cn.qingxiu.config.AppConfig;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.SQLException;

/** Shared JDBC pool for the small two-core deployment. */
public final class Db {
    private static volatile HikariDataSource pool;

    static {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException error) {
            throw new ExceptionInInitializerError(error);
        }
    }

    private Db() { }

    private static HikariDataSource pool() {
        HikariDataSource current = pool;
        if (current != null && !current.isClosed()) return current;
        synchronized (Db.class) {
            current = pool;
            if (current != null && !current.isClosed()) return current;
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl(AppConfig.get("DB_URL", ""));
            config.setUsername(AppConfig.get("DB_USER", "qingxiu"));
            config.setPassword(AppConfig.get("DB_PASSWORD", ""));
            config.setDriverClassName("com.mysql.cj.jdbc.Driver");
            config.setPoolName("qingxiu-db");
            config.setMaximumPoolSize(10);
            config.setMinimumIdle(2);
            config.setConnectionTimeout(10_000);
            config.setValidationTimeout(3_000);
            config.setIdleTimeout(300_000);
            config.setMaxLifetime(1_800_000);
            config.setInitializationFailTimeout(-1);
            pool = new HikariDataSource(config);
            return pool;
        }
    }

    public static Connection connection() throws SQLException {
        try {
            return pool().getConnection();
        } catch (RuntimeException error) {
            throw new SQLException("database unavailable", error);
        }
    }

    public static void close() {
        HikariDataSource current = pool;
        if (current != null) current.close();
    }
}
