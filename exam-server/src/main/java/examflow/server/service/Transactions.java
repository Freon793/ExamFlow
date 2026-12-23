package examflow.server.service;

import examflow.server.dao.Database;
import examflow.server.dao.DataException;
import java.sql.*;
import java.util.function.Function;

public record Transactions(Database database) {
    public <T> T run(Function<Connection, T> work) {
        try (Connection connection = database.open()) {
            connection.setAutoCommit(false);
            try {
                T result = work.apply(connection);
                connection.commit();
                return result;
            } catch (RuntimeException | SQLException e) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    e.addSuppressed(rollback);
                }
                throw e;
            }
        } catch (SQLException e) {
            throw new DataException(e);
        }
    }
}
