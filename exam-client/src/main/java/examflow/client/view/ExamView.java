package examflow.client.view;

import examflow.client.net.ExamClient;
import examflow.common.ConsoleInput;
import examflow.common.ExamData.*;
import examflow.common.Message;
import examflow.common.Results.Receipt;
import examflow.common.Message.*;

import java.io.IOException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;

import static examflow.common.Message.Type.*;

/** 题库、建考和候考界面。服务器拒绝输入时保留当前连接并返回菜单。 */
final class ExamView {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
            .withResolverStyle(ResolverStyle.STRICT);
    private final ConsoleInput input;
    private final ExamClient client;

    private final Profile user;

    ExamView(ConsoleInput input, ExamClient client, Profile user) {
        this.user = user;
        this.input = input;
        this.client = client;
    }

    void action(boolean teacher, String key) throws IOException {
        try {
            if (teacher) {
                switch (key) {
                    case "1" -> bank();
                    case "2" -> generate();
                    case "3" -> manage();
                    case "4" -> names(CLASS_LIST);
                    case "5" -> monitor();
                    case "6" -> results();
                    default -> System.out.println("请输入菜单中的编号。");
                }
            } else if ("1".equals(key)) {
                waiting();
            } else if ("2".equals(key)) {
                results();
            } else System.out.println("请输入菜单中的编号。");
        } catch (DateTimeException e) {
            System.out.println("日期无效，请按 年-月-日 时:分 输入。");
        } catch (IllegalArgumentException e) {
            System.out.println("输入格式或选项无效，请核对后重试。");
        }
    }

    private Payload call(Type type, Payload value) throws IOException {
        Message reply = client.request(type, value);
        if (!reply.success() || reply.data() == null || reply.data() instanceof Id) {
            System.out.println(reply.message());
        }
        return reply.data();
    }

    private void names(Type type) throws IOException {
        if (call(type, null) instanceof Classes names) {
            System.out.println((type == COURSES ? "课程 " : "班级 ") + String.join("、", names.names()));
        }
    }

    private void bank() throws IOException {
        while (client.connected()) {
            String operation = input.read("[1] 新增 [2] 查询 [3] 修改 [4] 启停 [5] 删除 [0] 返回");
            try {
                switch (operation) {
                    case "0" -> { return; }
                    case "1" -> edit(null);
                    case "2" -> search();
                    case "3", "4", "5" -> {
                        var id = new Id(Long.parseLong(input.read("试题编号")));
                        if (!(call(QUESTION, id) instanceof Question q)) continue;
                        display(q);
                        if ("3".equals(operation)) edit(q);
                        else {
                            boolean delete = "5".equals(operation);
                            String label = delete ? "删除" : q.enabled() ? "停用" : "启用";
                            if ("1".equals(input.read("[1] 确认" + label + " [0] 取消"))) {
                                call(delete ? DELETE_QUESTION : SET_ENABLED, new Change(q.id(), q.revision(), !q.enabled()));
                            }
                        }
                    }
                    default -> System.out.println("请输入菜单中的编号。");
                }
            } catch (IllegalArgumentException e) {
                System.out.println("请检查试题编号、题型或难度。");
            }
        }
    }

    private void search() throws IOException {
        String keyword = input.read("题干或知识点关键词（回车查全部）");
        String kind = input.read("[1] 单选 [2] 多选 [3] 判断（回车不限）");
        Kind filter = kind.isBlank() ? null : kind(kind);
        int offset = 0;
        while (call(SEARCH, new Search(keyword, filter, offset)) instanceof Questions page) {
            if (page.rows().length == 0) System.out.println("没有符合条件的试题。");
            for (var q : page.rows()) display(q);
            if (!page.hasMore() || !"1".equals(input.read("[1] 下一页 [0] 返回"))) break;
            offset += page.rows().length;
        }
    }

    private Kind kind(String number) {
        return switch (number) {
            case "1" -> Kind.SINGLE;
            case "2" -> Kind.MULTIPLE;
            case "3" -> Kind.JUDGE;
            default -> throw new IllegalArgumentException();
        };
    }

    private String field(String label, Object old) throws IOException {
        String text = input.read(old == null ? label : label + " [" + old + "]");
        return text.isEmpty() && old != null ? old.toString() : text;
    }

    private boolean yes(String label, Boolean old) throws IOException {
        String answer = field(label + "（1 是，0 否）", old == null ? null : old ? "1" : "0");
        if (!answer.matches("[01]")) throw new IllegalArgumentException();
        return "1".equals(answer);
    }

    private void edit(Question old) throws IOException {
        boolean create = old == null;
        names(COURSES);
        if (!create) System.out.println("回车保留原值。");
        String course = field("课程", create ? null : old.course());
        String chapter = field("章节", create ? null : old.chapter());
        String topic = field("主知识点", create ? null : old.topic());
        Kind kind = kind(field("[1] 单选 [2] 多选 [3] 判断", create ? null : old.kind().ordinal() + 1));
        String stem = field("题干", create ? null : old.stem());
        String[] options = new String[4];
        if (kind != Kind.JUDGE) {
            String[] previous = create ? new String[4] : new String[]{old.optA(), old.optB(), old.optC(), old.optD()};
            for (int i = 0; i < 4; i++) options[i] = field("选项 " + (char) ('A' + i), previous[i]);
        }
        String answer = field(kind == Kind.JUDGE ? "标准答案（1 对，0 错）" : "标准答案（如 A 或 AC）",
                create ? null : old.answerKey()).toUpperCase(Locale.ROOT);
        String explanation = field("解析（可空，输入 - 清除）", create ? null : old.explanation());
        int level = Integer.parseInt(field("难度 1 至 5", create ? null : old.level()));
        boolean shared = yes("公开此题", !create && old.scope() == Source.PUBLIC);
        boolean shuffle = kind != Kind.JUDGE && yes("允许选项乱序", create || old.shuffleOk());
        Question q = new Question(create ? 0 : old.id(), 0, course, chapter, topic, kind, stem,
                options[0], options[1], options[2], options[3], answer, "-".equals(explanation) ? "" : explanation,
                level, shared ? Source.PUBLIC : Source.PRIVATE, shuffle, create || old.enabled(), create ? 0 : old.revision());
        call(create ? CREATE_QUESTION : EDIT_QUESTION, q);
    }

    private void display(Question q) {
        System.out.printf("#%d  %s / %s / %s  %s  难度 %d  %s  %s  作者编号 %d%n%s%n",
                q.id(), q.course(), q.chapter(), q.topic(), q.kind().label, q.level(),
                q.scope() == Source.PUBLIC ? "公共" : "私有", q.enabled() ? "启用" : "停用", q.ownerId(), q.stem());
        if (q.kind() != Kind.JUDGE) {
            System.out.printf("A. %s  B. %s  C. %s  D. %s  %s%n", q.optA(), q.optB(), q.optC(), q.optD(),
                    q.shuffleOk() ? "可乱序" : "固定顺序");
        }
        System.out.println("标准答案 " + q.answerKey() + "  解析 " + q.explanation());
    }

    private int number(String label, Object initial) throws IOException {
        return Integer.parseInt(field(label, initial));
    }

    private Rules rules(Rules last) throws IOException {
        String course = field("课程", last == null ? null : last.course());
        int source = number("题源 [1] 私有 [2] 公共 [3] 混合", last == null ? 3 : last.source().ordinal() + 1);
        if (source < 1 || source > 3) throw new IllegalArgumentException();
        String chapter = optional("章节", last == null ? "" : last.chapter());
        String required = optional("必考知识点", last == null ? "" : last.required());
        String excluded = optional("排除知识点", last == null ? "" : last.excluded());
        Quota[] quotas = new Quota[3];
        int sum = 0;
        for (Kind kind : Kind.values()) {
            Quota prev = last == null ? new Quota(1, kind == Kind.SINGLE ? 2 : 4) : last.quota(kind);
            int count = number(kind.label + "题数", prev.count());
            int points = count == 0 ? 0 : number("每题分值", prev.points());
            sum += count * points;
            quotas[kind.ordinal()] = new Quota(count, points);
        }
        int total = number("试卷总分", sum);
        Targets prev = last == null ? Targets.NONE : last.targets();
        Targets targets = Targets.NONE;
        if (yes("使用进阶规则", !prev.equals(Targets.NONE))) {
            System.out.println("按分值设置占比，百分比填 0 到 100 的整数。软目标留空则忽略。");
            targets = new Targets(
                    optional("主知识点最低题量（如 集合:2,线程:1）", prev.minimums()),
                    optional("综合难度目标（如 55）", prev.difficulty()),
                    optional("允许偏差（百分点，默认 0）", prev.tolerance()),
                    optional("难度 1 至 5 级分值占比（如 10,20,40,20,10）", prev.levels()),
                    optional("章节分值占比（如 第一章:40,第二章:60）", prev.chapters()),
                    optional("期望覆盖的知识点（逗号分隔）", prev.topics()),
                    optional("最低覆盖率（如 90）", prev.coverage()));
        }
        return new Rules(course, Source.values()[source - 1], chapter, required, excluded,
                quotas[0], quotas[1], quotas[2], total, targets);
    }

    private String optional(String label, String original) throws IOException {
        String value = field(label + "（可空，- 清除）", original);
        return "-".equals(value) ? "" : value;
    }

    private void generate() throws IOException {
        names(COURSES);
        System.out.println("回车采用方括号中的值。多个知识点用逗号分隔。");
        Rules rules = null;
        boolean edit = true;
        boolean optimize = false;
        while (client.connected()) {
            if (edit) rules = rules(rules);
            var result = optimize ? call(OPTIMIZE, null) : call(GENERATE, rules);
            optimize = false;
            if (!(result instanceof Preview preview)) {
                if (!"1".equals(input.read("[1] 修改规则 [0] 返回"))) return;
                edit = true;
                continue;
            }
            System.out.printf("试卷预览  共 %d 题  %d 分%n", preview.size(), rules.total());
            for (Kind k : Kind.values()) {
                Quota quota = rules.quota(k);
                System.out.printf("%s %d 题 × %d 分 = %d 分%n", k.label, quota.count(), quota.points(),
                        quota.count() * quota.points());
            }
            System.out.println(preview.report());
            int index = 0;
            while (true) {
                for (Question q : preview.rows()) {
                    System.out.printf("第 %d 题（%d 分）%n", ++index, rules.quota(q.kind()).points());
                    display(q);
                }
                if (index == preview.size()) break;
                if (!"1".equals(input.read("[1] 继续预览 [0] 放弃"))) return;
                preview = (Preview) call(PREVIEW_PAGE, new Id(index));
                if (preview == null) return;
            }
            String action = input.read("[1] 保存草稿 [2] 重新抽取 [3] 修改规则 [4] 继续优化并保留较优卷 [0] 放弃");
            if ("1".equals(action)) {
                call(SAVE_DRAFT, new Text(input.read("考试名称")));
                return;
            }
            if ("0".equals(action)) return;
            optimize = "4".equals(action);
            edit = !optimize && !"2".equals(action);
        }
    }

    private boolean list() throws IOException {
        if (!(call(EXAMS, null) instanceof Exams exams)) return false;
        if (exams.rows().length == 0) {
            System.out.println("暂无考试。");
            return false;
        }
        for (var e : exams.rows()) {
            String state = switch (e.state()) {
                case "WAITING" -> "候考中";
                case "RUNNING" -> "考试中";
                case "COLLECTING" -> "收卷中";
                case "ENDED" -> "已结束";
                case "REVIEWING" -> "阅卷中";
                case "ARCHIVED" -> "已归档";
                case "RELEASED" -> "成绩已发布";
                case "DRAFT" -> "草稿";
                case "CANCELLED" -> "已取消";
                default -> "已发布";
            };
            System.out.printf("#%d  %s  %s  %s  %d 题 %d 分  %s%n", e.id(), e.title(), e.course(), state,
                    e.itemCount(), e.total(), e.startAt() == 0 ? "时间待定" : time(e.startAt()) + " 开考");
        }
        return true;
    }

    private String time(long millis) {
        return DATE.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    private void manage() throws IOException {
        if (!list()) return;
        String option = input.read("[1] 设置并发布草稿 [2] 取消已发布场次 [3] 归档 [4] 变更记录 [0] 返回");
        if ("0".equals(option)) return;
        long id = Long.parseLong(input.read("场次编号"));
        if ("3".equals(option)) {
            if ("1".equals(input.read("[1] 确认归档，归档后只读 [0] 返回"))) call(ARCHIVE, new Id(id));
            return;
        }
        if ("4".equals(option)) {
            if (call(HISTORY, new Id(id)) instanceof Classes history) {
                for (String line : history.names()) System.out.println(line);
            }
            return;
        }
        if ("2".equals(option)) {
            String reason = input.read("取消原因");
            if ("1".equals(input.read("[1] 确认取消考试 [0] 返回"))) call(CANCEL, new Cancel(id, reason));
            return;
        }
        if (!"1".equals(option)) return;
        names(CLASS_LIST);
        String start = field("开考时间 yyyy-MM-dd HH:mm", DATE.format(LocalDateTime.now().plusMinutes(10)));
        long at = LocalDateTime.parse(start, DATE).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        int duration = number("时长（分钟）", 120);
        int wait = number("提前候考分钟数", 15);
        int late = number("开考后多少分钟停止首次入场", Math.min(30, duration));
        int early = number("开考后多少分钟允许交卷", Math.min(30, duration));
        String classes = "", include = "", exclude = "";
        while (client.connected()) {
            System.out.println("多个班级或学号用逗号分隔，回车保留原值。");
            classes = optional("班级", classes);
            include = optional("额外加入学号", include);
            exclude = optional("排除学号", exclude);
            Plan plan = new Plan(id, at, duration, wait, late, early, classes, include, exclude);
            if (!(call(CHECK_ROSTER, plan) instanceof Roster roster)) {
                if ("1".equals(input.read("[1] 修改名单 [0] 返回"))) continue;
                return;
            }
            System.out.printf("场次 #%d  开考 %s  截止 %s  提前候考 %d 分钟  入场时限 %d 分钟  最早交卷 %d 分钟%n",
                    id, start, time(at + duration * 60_000L), wait, late, early);
            System.out.printf("应考 %d 人，待激活 %d 人%n", roster.total(), roster.pending());
            int shown = 0;
            while (true) {
                for (String student : roster.students()) System.out.println(student);
                shown += roster.students().length;
                if (shown == roster.total()) break;
                if (!"1".equals(input.read("[1] 继续核对 [0] 返回"))) return;
                roster = (Roster) call(ROSTER_PAGE, new Id(shown));
                if (roster == null) return;
            }
            String confirm = input.read("[1] 确认发布 [2] 修改名单 [0] 保留草稿");
            if ("2".equals(confirm)) continue;
            if ("1".equals(confirm)) call(PUBLISH, new Id(id));
            return;
        }
    }

    private void monitor() throws IOException {
        if (!list()) return;
        long id = Long.parseLong(input.read("监考场次编号"));
        int refresh = 0;
        int offset = 0;
        while (call(MONITOR, new examflow.common.Taking.Monitor(id, offset)) instanceof examflow.common.Taking.Report report) {
            System.out.printf("应考 %d  已入场 %d  未入场 %d  答题中 %d  已交卷 %d  入场后离线 %d%n",
                    report.expected(), report.entered(), report.expected() - report.entered(),
                    report.entered() - report.submitted(), report.submitted(), report.offline());
            for (String line : report.lines()) System.out.println(line);
            offset += report.lines().length;
            if (offset < report.expected() && report.lines().length > 0) continue;
            offset = 0;
            if (refresh == 0) {
                String choice = input.read("[1] 刷新 [2] 连续刷新五次（每 2 秒） [0] 返回");
                if (choice.equals("0")) return;
                if (choice.equals("2")) refresh = 5;
            }
            if (refresh > 0) {
                refresh--;
                if (!pause(2000)) return;
            }
        }
    }

    private boolean pause(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void results() throws IOException {
        if (!list()) return;
        long id = Long.parseLong(input.read("场次编号（0 返回）"));
        if (id > 0) new ResultView(input, client).run(id, user);
    }

    private void waiting() throws IOException {
        if (!list()) return;
        long id = Long.parseLong(input.read("场次编号（0 返回）"));
        if (id == 0) return;
        while (client.connected()) {
            Message reply = client.request(WAIT_ROOM, new Id(id));
            if (reply.data() instanceof Receipt receipt) {
                ResultView.show(receipt, user.id(), id);
                return;
            }
            if (!(reply.data() instanceof Room room)) {
                System.out.println(reply.message());
                return;
            }
            var exam = room.exam();
            System.out.printf("候考室  %s %s %s  %s  %d 题 %d 分%n", room.loginName(), room.name(),
                    room.className(), exam.title(), exam.itemCount(), exam.total());
            System.out.printf("开考 %s  时长 %d 分钟  距开考 %d 秒  连接正常%n", time(exam.startAt()),
                    exam.durationMin(), Math.max(0, (exam.startAt() - reply.timestamp() + 999) / 1000));
            long received = System.nanoTime();
            String choice = input.read("[1] 刷新 [2] 入场或续考 [3] 等待自动开考 [0] 返回");
            if ("0".equals(choice)) return;
            if ("3".equals(choice)) {
                long startTick = received + (exam.startAt() - reply.timestamp()) * 1_000_000L;
                while (client.connected()) {
                    long delay = (startTick - System.nanoTime()) / 1_000_000L;
                    if (delay <= 0) break;
                    if (delay < 10_000 || delay % 30_000 < 1000) {
                        System.out.println("距自动开考 " + (delay + 999) / 1000 + " 秒");
                    }
                    if (!pause(Math.min(delay, 1000))) return;
                }
            }
            if ("2".equals(choice) || "3".equals(choice)) {
                new AnswerView(input, client).run(user.id(), id);
                return;
            }
        }
    }
}
