package examflow.common;

/** 交卷回执与阅卷内容分开传输，发布前学生只收到回执。 */
public final class Results {
    private Results() {}

    public record Submit(long attempt, int session) implements Message.Payload {}
    public record Receipt(long attempt, long submittedAt, boolean automatic, boolean abnormal) implements Message.Payload {}
    public enum Filter { ALL, MISTAKES, BLANK }
    public record Review(long exam, String login, Filter filter, int offset) implements Message.Payload {}
    public record Details(String title, String[] lines, boolean more, boolean canRelease) implements Message.Payload {}
}
