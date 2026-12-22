package examflow.common;

import java.io.Serializable;

/** 线上协议。请求编号在一条连接内唯一，0 留给服务端通知。 */
public record Message(long requestId, Type type, boolean success, String message,
                      Payload data, long timestamp) implements Serializable {
    public enum Type { HEARTBEAT, ACTIVATE, LOGIN, LOGOUT, PROFILE, CLASS_LIST, RESPONSE, REPLACED }
    public enum Role { TEACHER, STUDENT }

    public sealed interface Payload extends Serializable permits Login, Activation, Profile, Classes {}

    public record Login(String loginName, String password) implements Payload {
        @Override public String toString() { return "Login[已隐藏]"; }
    }

    public record Activation(String loginName, String name, String code, String password) implements Payload {
        @Override public String toString() { return "Activation[已隐藏]"; }
    }

    public record Profile(long id, String loginName, String name, Role role, String className) implements Payload {}

    public record Classes(String[] names) implements Payload {}

    public static Message request(long id, Type type, Payload data) {
        return new Message(id, type, false, "", data, System.currentTimeMillis());
    }

    public Message ok(String text, Payload result) {
        return new Message(requestId, Type.RESPONSE, true, text, result, System.currentTimeMillis());
    }

    public Message error(String text) {
        return new Message(requestId, Type.RESPONSE, false, text, null, System.currentTimeMillis());
    }

    public static Message replaced() {
        return new Message(0, Type.REPLACED, false, "账号已在其他客户端登录，请重新登录。", null,
                System.currentTimeMillis());
    }
}
