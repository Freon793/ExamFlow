package examflow.server.view;

import examflow.common.ConsoleInput;
import examflow.server.net.ExamServer;
import examflow.server.service.AccountService;
import examflow.server.service.BankService;
import examflow.server.service.BusinessException;
import examflow.server.dao.DataException;

import java.io.IOException;

public final class AdminView {
    private final ConsoleInput input = new ConsoleInput();
    private final ExamServer server;
    private final AccountService accounts;
    private final BankService bank;

    public AdminView(ExamServer server, AccountService accounts, BankService bank) {
        this.bank = bank;
        this.server = server;
        this.accounts = accounts;
    }

    public void run() throws IOException {
        while (true) {
            System.out.println("\nExamFlow | 本机管理   [1] 运行状态  [2] 创建教师  [3] 学生建档  [4] 班级管理  [5] 课程管理  [0] 安全关闭");
            try {
                switch (input.read("请选择")) {
                    case "1" -> System.out.printf("端口 %d  当前连接 %d  已登录 %d  班级 %d  数据库正常%n",
                            server.port(), server.connections(), server.online(), accounts.classes().size());
                    case "2" -> {
                        accounts.createTeacher(input.read("教师账号"), input.read("姓名"), input.secret("密码（至少 8 位）"));
                        System.out.println("已创建教师账号。");
                    }
                    case "3" -> enroll();
                    case "4" -> {
                        System.out.println("已有班级 " + accounts.classes());
                        String name = input.read("新班级名称（回车返回）");
                        if (!name.isEmpty()) {
                            accounts.addClass(name);
                            System.out.println("已创建班级。");
                        }
                    }
                    case "5" -> {
                        System.out.println("已有课程 " + bank.courses());
                        String name = input.read("新课程名称（回车返回）");
                        if (!name.isEmpty()) {
                            bank.addCourse(name);
                            System.out.println("已创建课程。");
                        }
                    }
                    case "0" -> {
                        if (!server.hasActiveExam()) {
                            if (!"1".equals(input.read("将断开所有客户端，[1] 确认关闭 [0] 返回"))) continue;
                            // 管理员确认期间可能有考试开考。
                            if (!server.hasActiveExam()) return;
                        }
                        System.out.println("仍有考试进行中或答卷待收，已取消关闭。");
                    }
                    default -> System.out.println("请输入菜单中的编号。");
                }
            } catch (BusinessException e) {
                System.out.println(e.getMessage());
            } catch (DataException e) {
                System.out.println("数据库操作失败，请检查数据库连接和表结构。");
            }
        }
    }

    private void enroll() throws IOException {
        System.out.println("已有班级 " + accounts.classes());
        String login = input.read("学号");
        String name = input.read("姓名");
        String group = input.read("班级名称");
        while (true) {
            System.out.printf("学号 %s  姓名 %s  班级 %s%n", login, name, group);
            switch (input.read("[1] 确认建档 [2] 修改（回车保留） [0] 取消")) {
                case "1" -> {
                    try {
                        String code = accounts.enroll(login, name, group);
                        System.out.println("已建档，激活码仅显示一次，请单独交付给学生。激活码 " + code);
                        return;
                    } catch (BusinessException e) {
                        System.out.println(e.getMessage());
                    }
                }
                case "2" -> {
                    login = edit("学号", login);
                    name = edit("姓名", name);
                    group = edit("班级名称", group);
                }
                case "0" -> { return; }
                default -> System.out.println("请输入 1、2 或 0。");
            }
        }
    }

    private String edit(String label, String original) throws IOException {
        String value = input.read(label);
        return value.isEmpty() ? original : value;
    }
}
