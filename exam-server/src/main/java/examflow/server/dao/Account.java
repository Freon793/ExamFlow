package examflow.server.dao;

import examflow.common.Message.Profile;
import examflow.common.Message.Role;

/** 只在服务端使用，传给客户端前必须投影为 Profile。 */
public record Account(long id, String loginName, String name, Role role, String className,
                      String status, String passwordHash, String activationHash) {
    public Profile profile() {
        return new Profile(id, loginName, name, role, className);
    }

    @Override public String toString() {
        return "Account[id=" + id + ", role=" + role + ", status=" + status + "]";
    }
}
