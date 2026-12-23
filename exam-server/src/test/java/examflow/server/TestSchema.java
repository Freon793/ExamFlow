package examflow.server;

import examflow.server.dao.Database;
import java.nio.charset.StandardCharsets;

final class TestSchema {
    static void initialize(Database database) throws Exception {
        try (var connection = database.open();
             var sql = TestSchema.class.getResourceAsStream("/schema.sql");
             var statement = connection.createStatement()) {
            if (!"examflow_test".equals(connection.getCatalog())) throw new IllegalStateException("仅允许使用测试库");
            String script = new String(sql.readAllBytes(), StandardCharsets.UTF_8);
            for (String command : script.split(";")) {
                if (!command.isBlank()) statement.execute(command);
            }
        }
    }
}
