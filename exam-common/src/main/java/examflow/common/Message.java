package examflow.common;

import java.io.Serializable;

/** 线上协议。请求编号在一条连接内唯一，0 留给服务端通知。 */
public record Message(long requestId, Type type, boolean success, String message,
                      Payload data, long timestamp, boolean retryable) implements Serializable {
    public enum Type {
        HEARTBEAT, ACTIVATE, LOGIN, LOGOUT, PROFILE, CLASS_LIST, RESPONSE, REPLACED,
        COURSES, SEARCH, QUESTION, CREATE_QUESTION, EDIT_QUESTION, SET_ENABLED, DELETE_QUESTION,
        GENERATE, PREVIEW_PAGE, SAVE_DRAFT, CHECK_ROSTER, ROSTER_PAGE, PUBLISH, CANCEL, EXAMS, WAIT_ROOM, ENTER, SHEET_PAGE, SAVE_ANSWER, MONITOR,
        SUBMIT, RECEIPT, STATS, REVIEW, RELEASE, ARCHIVE, HISTORY, OPTIMIZE
    }
    public enum Role { TEACHER, STUDENT }

    public sealed interface Payload extends Serializable permits Login, Activation, Profile, Classes,
            ExamData.Question, ExamData.Search, ExamData.Questions, ExamData.Change, ExamData.Id, ExamData.Text,
            ExamData.Rules, ExamData.Preview, ExamData.Plan, ExamData.Roster, ExamData.Cancel, ExamData.Exams, ExamData.Room,
            Taking.Page, Taking.Answer, Taking.Ack, Taking.Sheet, Taking.Monitor, Taking.Report,
            Results.Submit, Results.Receipt, Results.Review, Results.Details {}

    public record Login(String loginName, String password, String device) implements Payload {
        public Login(String loginName, String password) {
            this(loginName, password, java.util.UUID.randomUUID().toString());
        }
        @Override public String toString() { return "Login[已隐藏]"; }
    }

    public record Activation(String loginName, String name, String code, String password) implements Payload {
        @Override public String toString() { return "Activation[已隐藏]"; }
    }

    public record Profile(long id, String loginName, String name, Role role, String className) implements Payload {}

    public record Classes(String[] names) implements Payload {}

    public static Message request(long id, Type type, Payload data) {
        return new Message(id, type, false, "", data, System.currentTimeMillis(), false);
    }

    public Message ok(String text, Payload result) {
        return new Message(requestId, Type.RESPONSE, true, text, result, System.currentTimeMillis(), false);
    }

    public Message error(String text) {
        return new Message(requestId, Type.RESPONSE, false, text, null, System.currentTimeMillis(), false);
    }

    public Message temporaryError() {
        return new Message(requestId, Type.RESPONSE, false, "服务暂时不可用，请稍后重试。", null,
                System.currentTimeMillis(), true);
    }

    public static Message replaced() {
        return new Message(0, Type.REPLACED, false, "账号已在其他客户端登录，请重新登录。", null,
                System.currentTimeMillis(), false);
    }
}
