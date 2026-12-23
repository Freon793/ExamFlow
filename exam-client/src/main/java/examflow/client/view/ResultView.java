package examflow.client.view;

import examflow.client.dao.AnswerStore;
import examflow.client.net.ExamClient;
import examflow.common.ConsoleInput;
import examflow.common.ExamData.Id;
import examflow.common.Message.*;
import examflow.common.Results.*;
import examflow.common.Taking.Monitor;

import java.io.IOException;
import java.time.*;
import java.time.format.DateTimeFormatter;

import static examflow.common.Message.Type.*;

record ResultView(ConsoleInput input, ExamClient client) {
    static void show(Receipt receipt, long user, long exam) {
        var at = Instant.ofEpochMilli(receipt.submittedAt()).atZone(ZoneId.systemDefault());
        System.out.printf("交卷回执 #%d  %s  %s%s%n", receipt.attempt(),
                receipt.automatic() ? "到点收卷" : "主动交卷",
                at.format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")),
                receipt.abnormal() ? "  离线异常，仅计已同步答案" : "");
        try {
            AnswerStore.clear(user, exam, receipt.attempt());
        } catch (IOException e) {
            System.out.println("本机暂存清理失败，服务端回执有效。");
        }
    }

    boolean receipt(long user, long exam) throws IOException {
        var reply = client.request(RECEIPT, new Id(exam));
        if (reply.data() instanceof Receipt receipt) {
            show(receipt, user, exam);
            return true;
        }
        System.out.println(reply.message());
        return false;
    }

    void run(long exam, Profile user) throws IOException {
        boolean teacher = user.role() == Role.TEACHER;
        boolean canRelease = false;
        if (teacher) {
            var stats = pages(exam, null, Filter.ALL);
            if (stats == null) return;
            canRelease = stats.canRelease();
        } else if (!receipt(user.id(), exam)) return;

        while (client.connected()) {
            String choice = input.read("[1] 查看原卷 [2] 查看错题 [4] 未答题 " + (canRelease ? "[3] 统一发布成绩 " : "") + "[0] 返回");
            if ("0".equals(choice)) return;
            if (canRelease && "3".equals(choice)) {
                if ("1".equals(input.read("已复核成绩及异常记录？[1] 确认全场发布 [0] 返回"))) {
                    System.out.println(client.request(RELEASE, new Id(exam)).message());
                    return;
                }
            } else if (choice.matches("[124]")) {
                String login = teacher ? input.read("考生学号") : user.loginName();
                pages(exam, login, switch (choice) {
                    case "2" -> Filter.MISTAKES;
                    case "4" -> Filter.BLANK;
                    default -> Filter.ALL;
                });
            } else System.out.println("请输入菜单中的编号。");
        }
    }

    private Details pages(long exam, String login, Filter filter) throws IOException {
        int offset = 0;
        while (true) {
            var reply = login == null ? client.request(STATS, new Monitor(exam, offset))
                    : client.request(REVIEW, new Review(exam, login, filter, offset));
            if (!(reply.data() instanceof Details page)) {
                System.out.println(reply.message());
                return null;
            }
            System.out.println(page.title());
            for (String line : page.lines()) System.out.println(line);
            if (page.lines().length == 0) {
                System.out.println(filter == Filter.BLANK ? "没有未答题。" : "没有错题。");
            }
            if (!page.more()) return page;
            if (!"1".equals(input.read("[1] 下一页 [0] 返回"))) return null;
            offset += page.lines().length;
        }
    }
}
