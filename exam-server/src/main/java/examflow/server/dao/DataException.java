package examflow.server.dao;

import java.sql.SQLException;

public final class DataException extends RuntimeException {
    public DataException(SQLException cause) {
        super("数据库操作失败", cause);
    }
}
