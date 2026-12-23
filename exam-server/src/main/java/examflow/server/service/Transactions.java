package examflow.server.service;

import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import java.util.function.Function;

/** 一个业务动作对应一个 SqlSession，跨 Mapper 的修改一起提交。 */
public record Transactions(SqlSessionFactory factory) {
    public <T> T run(Function<SqlSession, T> work) {
        try (var session = factory.openSession(false)) {
            try {
                T result = work.apply(session);
                session.commit();
                return result;
            } catch (RuntimeException e) {
                session.rollback();
                throw e;
            }
        }
    }
}
