package examflow.common;

import java.io.Serializable;

/** 教师的题库和组卷消息与学生的候考消息分开定义。 */
public final class ExamData {
    private ExamData() {}

    public enum Kind {
        SINGLE("单选"), MULTIPLE("多选"), JUDGE("判断");
        public final String label;
        Kind(String label) { this.label = label; }
    }

    public enum Source { PRIVATE, PUBLIC, MIXED }

    public record Question(long id, long ownerId, String course, String chapter, String topic,
                           Kind kind, String stem, String optA, String optB, String optC, String optD,
                           String answerKey, String explanation, int level, Source scope,
                           boolean shuffleOk, boolean enabled, int revision) implements Message.Payload {}

    public record Search(String keyword, Kind kind, int offset) implements Message.Payload {}
    public record Questions(Question[] rows, boolean hasMore) implements Message.Payload {}
    public record Change(long id, int revision, boolean enabled) implements Message.Payload {}
    public record Id(long id) implements Message.Payload {}
    public record Text(String value) implements Message.Payload {}

    public record Quota(int count, int points) implements Serializable {}
    /** 百分比输入统一用 0 到 100，空字符串表示不启用该目标。 */
    public record Targets(String minimums, String difficulty, String tolerance, String levels,
                          String chapters, String topics, String coverage) implements Serializable {
        public static final Targets NONE = new Targets("", "", "", "", "", "", "");
    }

    public record Rules(String course, Source source, String chapter, String required, String excluded,
                        Quota single, Quota multiple, Quota judge, int total, Targets targets) implements Message.Payload {
        public Rules(String course, Source source, String chapter, String required, String excluded,
                     Quota single, Quota multiple, Quota judge, int total) {
            this(course, source, chapter, required, excluded, single, multiple, judge, total, Targets.NONE);
        }

        public Quota quota(Kind kind) {
            return switch (kind) {
                case SINGLE -> single;
                case MULTIPLE -> multiple;
                case JUDGE -> judge;
            };
        }
    }

    public record Preview(Rules rules, Question[] rows, int size, String report) implements Message.Payload {}
    public record Plan(long examId, long startAt, int durationMin, int waitMin, int lateMin, int earlyMin,
                       String classes, String include, String exclude) implements Message.Payload {}
    public record Roster(String[] students, int pending, int total) implements Message.Payload {}
    public record Cancel(long examId, String reason) implements Message.Payload {}

    // startAt 为 Unix 毫秒，草稿尚未安排时间时取 0。
    public record ExamInfo(long id, String title, String course, String state, long startAt,
                           int durationMin, int waitMin, int lateMin, int earlyMin, int total,
                           int itemCount, int memberCount) implements Serializable {}
    public record Exams(ExamInfo[] rows) implements Message.Payload {}
    public record Room(ExamInfo exam, String loginName, String name, String className) implements Message.Payload {}
}
