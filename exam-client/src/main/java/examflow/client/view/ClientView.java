package examflow.client.view;

import examflow.client.net.ExamClient;
import examflow.common.ConsoleInput;
import examflow.common.Message;
import examflow.common.Message.*;

import java.io.IOException;

public final class ClientView {
    private final ConsoleInput input = new ConsoleInput();

    public void run(String host, int port) throws IOException {
        while (true) {
            try (var client = new ExamClient(host, port, text -> System.out.println("\n" + text))) {
                System.out.printf("ExamFlow 已连接 %s:%d%n", host, port);
                if (menu(client)) return;
            } catch (java.io.EOFException e) {
                return;
            } catch (IOException e) {
                System.out.println("连接不可用。未收到确认的操作请在重新登录后核实。");
            }
            if (!"1".equals(input.read("[1] 重新连接 [0] 退出"))) return;
        }
    }

    private boolean menu(ExamClient client) throws IOException {
        while (client.connected()) {
            String choice = input.read("\n[1] 登录 [2] 学生注册 [0] 退出");
            if (!client.connected()) break;
            switch (choice) {
                case "1" -> {
                    var login = new Login(input.read("账号或学号"), input.secret("密码"), examflow.client.dao.AnswerStore.device());
                    Message reply = client.request(Type.LOGIN, login);
                    System.out.println(reply.message());
                    if (reply.success() && reply.data() instanceof Profile profile) {
                        home(client, profile);
                    }
                }
                case "2" -> {
                    var data = new Activation(input.read("学号"), input.read("姓名"),
                            input.secret("激活码").strip(), input.secret("新密码（至少 8 位）"));
                    System.out.println(client.request(Type.ACTIVATE, data).message());
                }
                case "0" -> {
                    if ("1".equals(input.read("[1] 确认退出 [0] 返回"))) return true;
                }
                default -> System.out.println("请输入菜单中的编号。");
            }
        }
        return false;
    }

    private void home(ExamClient client, Profile profile) throws IOException {
        boolean teacher = profile.role() == Role.TEACHER;
        showProfile(profile);
        var exam = new ExamView(input, client, profile);
        while (client.connected()) {
            String choice = input.read(teacher
                    ? "[1] 题库 [2] 组卷与预览 [3] 场次与发布 [4] 查看班级 [5] 实时监考 [6] 成绩复核与发布 [9] 本人信息 [0] 退出登录"
                    : "[1] 我的考试 [2] 回执与成绩 [9] 本人信息 [0] 退出登录");
            if (!client.connected()) return;
            if ("0".equals(choice)) {
                System.out.println(client.request(Type.LOGOUT, null).message());
                return;
            }
            if ("9".equals(choice)) {
                Message reply = client.request(Type.PROFILE, null);
                if (reply.data() instanceof Profile user) showProfile(user);
                else System.out.println(reply.message());
            } else {
                exam.action(teacher, choice);
            }
        }
    }

    private void showProfile(Profile user) {
        String role = user.role() == Role.TEACHER ? "教师" : "学生";
        System.out.printf("%s  %s  %s  %s%n", role, user.loginName(), user.name(),
                user.className() == null ? "" : user.className());
    }
}
