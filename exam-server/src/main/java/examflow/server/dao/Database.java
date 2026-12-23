package examflow.server.dao;

import java.sql.*;
import java.util.Properties;

public final class Database {
    private final String url, user, password;

    public Database(Properties config) {
        url = config.getProperty("db.url");
        user = config.getProperty("db.user");
        password = config.getProperty("db.password");
    }

    public void checkSchema() throws SQLException {
        var missing = new java.util.LinkedHashSet<>(java.util.List.of("class_group", "user_account", "course",
                "knowledge", "question", "exam", "paper", "paper_item", "exam_member", "attempt",
                "attempt_item", "exam_event"));
        try (var c = open(); var statement = c.prepareStatement(
                "SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()");
             var rows = statement.executeQuery()) {
            while (rows.next()) missing.remove(rows.getString(1));
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("数据库缺少 " + missing + "，请在当前库执行 schema.sql。");
        }
    }

    public Connection open() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }
}
