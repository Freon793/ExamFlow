package examflow.server.dao;


import java.sql.*;
import java.util.*;
import examflow.common.Message.Role;

public final class AccountDao extends Jdbc {
    public AccountDao(Connection connection) { super(connection); }

    public void addClass(String name) {
        update("""
            INSERT INTO class_group(name) VALUES (?)
            """,
                name);
    }

    public List<String> listClasses() {
        return query("""
            SELECT name FROM class_group ORDER BY name
            """,
                r -> r.getString(1));
    }

    public void addTeacher(String loginName, String name, String passwordHash) {
        update("""
            INSERT INTO user_account(login_name, name, role, status, password_hash)
            VALUES (?, ?, 'TEACHER', 'ACTIVE', ?)
            """,
                loginName, name, passwordHash);
    }

    public int addStudent(String loginName, String name, String className, String activationHash) {
        return update("""
            INSERT INTO user_account(login_name, name, role, class_id, status, activation_hash)
            SELECT ?, ?, 'STUDENT', id, 'PENDING', ?
            FROM class_group WHERE name = ?
            """,
                loginName, name, activationHash, className);
    }

    public Account find(String loginName) {
        return one("""
            SELECT a.id, a.login_name, a.name, a.role, c.name AS class_name,
                   a.status, a.password_hash, a.activation_hash
            FROM user_account a LEFT JOIN class_group c ON c.id = a.class_id
            WHERE a.login_name = ?
            """,
                r -> new Account(r.getLong("id"), r.getString("login_name"), r.getString("name"),
                    Role.valueOf(r.getString("role")), r.getString("class_name"), r.getString("status"),
                    r.getString("password_hash"), r.getString("activation_hash")), loginName);
    }

    public int activate(long id, String activationHash, String passwordHash) {
        return update("""
            UPDATE user_account
            SET password_hash = ?, activation_hash = NULL, status = 'ACTIVE'
            WHERE id = ? AND role = 'STUDENT' AND status = 'PENDING'
              AND activation_hash = ?
            """,
                passwordHash, id, activationHash);
    }
}
