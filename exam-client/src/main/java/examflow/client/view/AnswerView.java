package examflow.client.view;

import examflow.client.dao.AnswerStore;
import examflow.client.net.ExamClient;
import examflow.common.ConsoleInput;
import examflow.common.ExamData.Id;
import examflow.common.Message;
import examflow.common.Taking;
import examflow.common.Results.*;
import examflow.common.Taking.*;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

import static examflow.common.Message.Type.*;

final class AnswerView {
    private final ConsoleInput input;
    private final ExamClient client;
    private final List<Item> items = new ArrayList<>();
    private final Set<Integer> marks = new HashSet<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private AnswerStore store;
    private volatile long end;
    private volatile boolean stopped;
    private volatile String lastAck = "本次暂无";
    private volatile String status = "在线";

    AnswerView(ConsoleInput input, ExamClient client) {
        this.input = input;
        this.client = client;
    }

    private void calibrate(long deadline, long serverTime) {
        end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(deadline - serverTime);
    }

    private long remaining() {
        return Math.max(0, TimeUnit.NANOSECONDS.toSeconds(end - System.nanoTime() + 999_999_999L));
    }

    void run(long user, long exam) throws IOException {
        Message reply = client.request(ENTER, new Id(exam));
        if (!(reply.data() instanceof Sheet sheet)) {
            System.out.println(reply.message());
            return;
        }
        calibrate(sheet.deadline(), reply.timestamp());
        items.addAll(Arrays.asList(sheet.items()));
        while (items.size() < sheet.count()) {
            var page = new Page(sheet.attempt(), sheet.session(), items.size());
            reply = client.request(SHEET_PAGE, page);
            if (!(reply.data() instanceof Sheet next)) {
                System.out.println(reply.message());
                return;
            }
            items.addAll(Arrays.asList(next.items()));
        }
        store = new AnswerStore(AnswerStore.root(), user, exam, sheet, items);
        if (store.conflict()) System.out.println("缓存损坏或同版冲突，已恢复服务端确认记录。");
        System.out.println("进入答题。P 上题  N 下题  G 跳转  M 标记  R 清空  T 答题卡  S 交卷  Q 暂离");
        timer.scheduleWithFixedDelay(() -> sync(sheet.deadline()), 0, 2, TimeUnit.SECONDS);
        try {
            int pos = 0;
            while (!stopped && !client.replaced() && remaining() > 0) {
                Item item = items.get(pos);
                show(item);
                String command = input.read("答案或指令").toUpperCase(Locale.ROOT);
                if (stopped || client.replaced() || remaining() == 0) break;
                switch (command) {
                    case "S" -> {
                        if (submit(sheet, user, exam)) return;
                    }
                    case "Q" -> {
                        System.out.println("已暂离，待同步答案保留在本机，考试继续计时。");
                        return;
                    }
                    case "P" -> pos = Math.max(0, pos - 1);
                    case "N" -> pos = Math.min(items.size() - 1, pos + 1);
                    case "M" -> { if (!marks.add(pos)) marks.remove(pos); }
                    case "T", "G" -> {
                        if (command.equals("T")) card(pos);
                        try {
                            int target = Integer.parseInt(input.read("题号（0 返回）"));
                            if (target > 0 && target <= items.size()) pos = target - 1;
                        } catch (NumberFormatException e) { System.out.println("题号无效。"); }
                    }
                    default -> {
                        String value = command.equals("R") ? "" : command;
                        if (command.isEmpty() || !Taking.valid(item.kind(), value)) {
                            System.out.println("答案格式错误，原答案已保留。");
                            continue;
                        }
                        try {
                            store.edit(item, value);
                            if (client.connected()) timer.execute(() -> sync(sheet.deadline()));
                            if (!value.isEmpty() && pos + 1 < items.size()) pos++;
                            else if (!value.isEmpty()) card(pos);
                        } catch (IOException e) {
                            System.out.println("暂存文件写入失败，本次修改未保存。");
                        }
                    }
                }
            }
            if (remaining() == 0) {
                System.out.println("已到截止时间，停止作答。可在回执与成绩中确认收卷。");
                if (client.connected()) new ResultView(input, client).receipt(user, exam);
            }
        } finally {
            timer.shutdownNow();
            try {
                timer.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private boolean submit(Sheet sheet, long user, long exam) throws IOException {
        sync(sheet.deadline());
        long blank = items.stream().filter(item -> store.value(item).isEmpty()).count();
        int pending = store.queue().size();
        System.out.printf("已答 %d  未答 %d  待同步 %d%n", items.size() - blank, blank, pending);
        if (stopped || !client.connected() || pending > 0) {
            System.out.println("暂不能交卷，请检查连接及同步状态。");
            return false;
        }
        if (!"1".equals(input.read("[1] 确认交卷，交卷后不能修改 [0] 返回"))) return false;
        try {
            var reply = client.request(SUBMIT, new Submit(sheet.attempt(), sheet.session()));
            if (reply.data() instanceof Receipt receipt) {
                stopped = true;
                ResultView.show(receipt, user, exam);
                return true;
            }
            System.out.println(reply.message());
            return false;
        } catch (IOException e) {
            System.out.println("未收到交卷确认。重连后请先在回执与成绩中核对。");
            throw e;
        }
    }

    private synchronized void sync(long deadline) {
        if (stopped || client.replaced()) return;
        if (remaining() == 0) {
            stopped = true;
            System.out.println("\n考试截止，已停止作答，请按回车返回。");
            return;
        }
        if (!client.connected()) {
            status = "离线，Q 暂离后重连并重新入场可补传";
            return;
        }
        for (Answer answer : store.queue()) {
            if (remaining() == 0 || Thread.currentThread().isInterrupted()) return;
            try {
                Message reply = client.request(SAVE_ANSWER, answer);
                calibrate(deadline, reply.timestamp());
                if (reply.data() instanceof Ack ack) {
                    store.confirm(ack);
                    lastAck = java.time.Instant.ofEpochMilli(reply.timestamp()).atZone(java.time.ZoneId.systemDefault())
                            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
                    status = "在线";
                    if (ack.conflict()) System.out.println("\n答案版本冲突，已读取服务端记录。");
                    if (store.queue().isEmpty()) System.out.println("\n已同步，继续输入答案或指令。");
                } else {
                    System.out.println("\n" + reply.message());
                    if (!reply.retryable()) stopped = true;
                    return;
                }
            } catch (IOException e) {
                status = "同步中断，待重试";
                return;
            }
        }
    }

    private void show(Item item) {
        long left = remaining();
        System.out.printf("%n第 %d/%d 题  %s %d 分  剩余 %02d:%02d:%02d  %s  待同步 %d  最近确认 %s%n%s%n",
                item.number(), items.size(), item.kind().label, item.points(), left / 3600, left / 60 % 60,
                left % 60, status, store.queue().size(), lastAck, item.stem());
        for (int i = 0; i < item.options().length; i++) {
            System.out.println((char) ('A' + i) + ". " + item.options()[i]);
        }
        String answer = store.value(item);
        System.out.println("当前答案 " + (answer.isEmpty() ? "未答" : answer)
                + (marks.contains(item.number() - 1) ? "  已标记" : ""));
    }

    private void card(int pos) {
        for (Item item : items) {
            int i = item.number() - 1;
            System.out.printf("%d %s%s%s%n", item.number(), i == pos ? "当前 " : "",
                    store.value(item).isEmpty() ? "未答" : "已答", marks.contains(i) ? " 已标记" : "");
        }
    }
}
