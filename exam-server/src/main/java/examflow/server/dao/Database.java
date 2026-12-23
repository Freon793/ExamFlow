package examflow.server.dao;

import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

import java.util.Properties;

public final class Database implements AutoCloseable {
    private final PooledDataSource pool;
    private final SqlSessionFactory factory;

    public Database(Properties properties) {
        pool = new PooledDataSource("com.mysql.cj.jdbc.Driver", properties.getProperty("db.url"),
                properties.getProperty("db.user"), properties.getProperty("db.password"));
        pool.setPoolPingEnabled(true);
        pool.setPoolPingQuery("SELECT 1");
        pool.setPoolPingConnectionsNotUsedFor(30000);
        var config = new Configuration(new Environment("examflow", new JdbcTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        config.setArgNameBasedConstructorAutoMapping(true);
        config.addMapper(AccountMapper.class);
        config.addMapper(BankMapper.class);
        config.addMapper(ExamMapper.class);
        factory = new SqlSessionFactoryBuilder().build(config);
    }

    public SqlSessionFactory sessions() {
        return factory;
    }

    @Override public void close() {
        pool.forceCloseAll();
    }
}
