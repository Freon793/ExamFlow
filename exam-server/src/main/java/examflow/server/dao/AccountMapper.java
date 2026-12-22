package examflow.server.dao;

import java.util.List;

public interface AccountMapper {
    void addClass(String name);
    List<String> listClasses();
    void addTeacher(String loginName, String name, String passwordHash);
    int addStudent(String loginName, String name, String className, String activationHash);
    Account find(String loginName);
    int activate(long id, String activationHash, String passwordHash);
}
