package examflow.common;

import java.io.Serializable;
import examflow.common.ExamData.Kind;

public final class Taking {
    private Taking() {}

    public record Page(long attempt, int session, int offset) implements Message.Payload {}
    public record Answer(long attempt, int session, long item, int revision, String value) implements Message.Payload {}
    public record Ack(long item, int revision, String value, boolean conflict) implements Message.Payload {}

    // 仅含显示顺序下的选项和本人答案。答题期间不传输原始映射、标准答案和解析。
    public record Item(long id, int number, Kind kind, int points, String stem, String[] options,
                       String answer, int revision) implements Serializable {}
    public record Sheet(long attempt, int session, long deadline, int count, Item[] items) implements Message.Payload {}

    public record Monitor(long exam, int offset) implements Message.Payload {}
    public record Report(int expected, int entered, int submitted, int offline, String[] lines) implements Message.Payload {}

    public static boolean valid(Kind kind, String value) {
        if (value == null) return false;
        if (value.isEmpty()) return true;
        return switch (kind) {
            case SINGLE -> value.matches("[A-D]");
            case JUDGE -> value.matches("[01]");
            case MULTIPLE -> value.matches("[A-D]{1,4}") && value.chars().distinct().count() == value.length();
        };
    }
}
