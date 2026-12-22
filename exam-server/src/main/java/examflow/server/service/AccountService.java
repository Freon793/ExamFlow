package examflow.server.service;

import examflow.common.Message.*;
import examflow.server.dao.Account;
import examflow.server.dao.AccountMapper;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.session.SqlSessionFactory;

import java.sql.SQLException;
import java.util.List;
import java.util.function.Function;

public final class AccountService {
    private final SqlSessionFactory sessions;

    public AccountService(SqlSessionFactory sessions) {
        this.sessions = sessions;
    }

    public void addClass(String name) {
        checkName(name);
        transaction(mapper -> {
            mapper.addClass(name);
            return null;
        });
    }

    public List<String> classes() {
        return transaction(AccountMapper::listClasses);
    }

    public void checkDatabase() {
        // 即使还没有账号，也要在监听前检查两张表及查询所需的字段。
        transaction(mapper -> mapper.find(""));
    }

    public void createTeacher(String login, String name, String password) {
        checkLogin(login);
        checkName(name);
        checkPassword(password);
        String hash = Secrets.hash(password);
        transaction(mapper -> {
            mapper.addTeacher(login, name, hash);
            return null;
        });
    }

    public String enroll(String login, String name, String className) {
        checkLogin(login);
        checkName(name);
        checkName(className);
        String code = Secrets.newCode();
        String hash = Secrets.hash(code);
        return transaction(mapper -> {
            if (mapper.addStudent(login, name, className, hash) != 1) {
                throw new BusinessException("未找到班级，请先建班。");
            }
            return code;
        });
    }

    public void activate(Activation input) {
        checkLogin(input.loginName());
        checkName(input.name());
        checkPassword(input.password());
        Account account = transaction(mapper -> mapper.find(input.loginName()));
        if (account == null || account.role() != Role.STUDENT || !"PENDING".equals(account.status())
                || !account.name().equals(input.name()) || !Secrets.matches(input.code(), account.activationHash())) {
            throw new BusinessException("档案或激活码不匹配，或账号已激活。");
        }
        // 摘要运算期间不占用数据库连接。最终以条件更新影响的行数为准。
        String hash = Secrets.hash(input.password());
        int rows = transaction(mapper -> mapper.activate(account.id(), account.activationHash(), hash));
        if (rows != 1) throw new BusinessException("激活码已失效或账号状态发生变化。");
    }

    public Profile login(Login input) {
        checkLogin(input.loginName());
        Account account = transaction(mapper -> mapper.find(input.loginName()));
        if (account == null || !"ACTIVE".equals(account.status())
                || !Secrets.matches(input.password(), account.passwordHash())) {
            throw new BusinessException("账号或密码错误，或账号不可用。");
        }
        return account.profile();
    }

    private <T> T transaction(Function<AccountMapper, T> work) {
        try (var session = sessions.openSession(false)) {
            try {
                T result = work.apply(session.getMapper(AccountMapper.class));
                session.commit();
                return result;
            } catch (RuntimeException e) {
                session.rollback();
                throw e;
            }
        } catch (PersistenceException e) {
            if (e.getCause() instanceof SQLException sql && sql.getErrorCode() == 1062) {
                throw new BusinessException("账号或班级名称已存在。");
            }
            throw e;
        }
    }

    private static void checkLogin(String login) {
        if (login == null || !login.matches("[A-Za-z0-9_.-]{1,32}")) {
            throw new BusinessException("账号限 1 至 32 位英文字母、数字、点、下划线或短横线。");
        }
    }

    private static void checkName(String text) {
        if (text == null || text.isBlank() || !text.equals(text.strip()) || text.length() > 64
                || text.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessException("姓名和班级名需为 1 至 64 个字符，首尾不能有空格。");
        }
    }

    private static void checkPassword(String password) {
        if (password == null || password.isBlank() || password.length() < 8 || password.length() > 128) {
            throw new BusinessException("密码需为 8 至 128 个字符，不能全为空白。");
        }
    }
}
