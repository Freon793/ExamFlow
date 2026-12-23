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

    public Connection open() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }
}
