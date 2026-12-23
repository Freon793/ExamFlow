package examflow.server.dao;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/** DAO 共享当前事务的连接，只关闭本次语句和结果集。 */
abstract class Jdbc {
    private final Connection connection;

    Jdbc(Connection connection) {
        this.connection = connection;
    }

    @FunctionalInterface
    interface Row<T> {
        T read(ResultSet rs) throws SQLException;
    }

    private void bind(PreparedStatement statement, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object value = args[i];
            statement.setObject(i + 1, value instanceof Enum<?> code ? code.name() : value);
        }
    }

    int update(String sql, Object... args) {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, args);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataException(e);
        }
    }

    <T> List<T> query(String sql, Row<T> row, Object... args) {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, args);
            try (ResultSet rs = statement.executeQuery()) {
                List<T> result = new ArrayList<>();
                while (rs.next()) result.add(row.read(rs));
                return result;
            }
        } catch (SQLException e) {
            throw new DataException(e);
        }
    }

    <T> T one(String sql, Row<T> row, Object... args) {
        List<T> rows = query(sql, row, args);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
