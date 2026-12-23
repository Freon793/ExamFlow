package examflow.server.net;

import examflow.common.Message;
import examflow.common.Results.*;
import examflow.server.service.ResultService;
import examflow.server.service.SubmissionService;
import examflow.common.Taking.*;
import examflow.server.service.AttemptService;
import examflow.common.ExamData.*;
import examflow.server.service.BankService;
import examflow.server.service.ExamService;
import examflow.common.Message.*;
import examflow.common.ObjectChannel;
import examflow.server.service.AccountService;
import examflow.server.service.BusinessException;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

final class Dispatcher {
    static final class Session {
        final ObjectChannel channel;
        Profile profile;
        String device;
        long exam;
        ExamService.Candidate candidate;
        ExamService.Confirmation confirmation;

        Session(ObjectChannel channel) {
            this.channel = channel;
        }
    }

    private final AccountService accounts;
    private final ConcurrentHashMap<Long, Session> online = new ConcurrentHashMap<>();

    private final BankService bank;
    private final ExamService exams;

    private final AttemptService attempts;
    private final ResultService results;
    private final SubmissionService submissions;

    void collectDue() {
        submissions.collectDue();
    }

    Dispatcher(AccountService accounts, BankService bank, ExamService exams, AttemptService attempts) {
        results = new ResultService(attempts.tx(), attempts.clock());
        submissions = new SubmissionService(attempts.tx(), attempts.clock(), online::containsKey);
        this.attempts = attempts;
        this.bank = bank;
        this.exams = exams;
        this.accounts = accounts;
    }

    int onlineCount() {
        return online.size();
    }

    void logout(Session session) {
        if (session.profile != null) {
            // 被替换的旧连接迟到的清理动作不能删除新会话。
            online.remove(session.profile.id(), session);
            session.profile = null;
            session.exam = 0;
            session.candidate = null;
            session.confirmation = null;
        }
    }

    Message handle(Session session, Message request) {
        try {
            if (request.requestId() <= 0 || request.success()) return request.error("无效的请求。");
            if (request.data() != null && switch (request.type()) {
                case HEARTBEAT, LOGOUT, PROFILE, CLASS_LIST, COURSES, EXAMS, OPTIMIZE -> true;
                default -> false;
            }) {
                return request.error("请求数据与操作不匹配。");
            }
            if (session.profile != null && online.get(session.profile.id()) != session) {
                return request.error("会话已失效。");
            }
            return switch (request.type()) {
                case HEARTBEAT -> request.ok("在线", null);
                case ACTIVATE -> {
                    if (session.profile != null) yield request.error("请先退出登录。");
                    if (!(request.data() instanceof Activation input)) yield request.error("请提交激活资料。");
                    accounts.activate(input);
                    yield request.ok("激活成功，请使用新密码登录。", null);
                }
                case LOGIN -> {
                    if (session.profile != null) yield request.error("请先退出登录。");
                    if (!(request.data() instanceof Login input)) yield request.error("请提交登录资料。");
                    Profile profile = accounts.login(input);
                    if (profile.role() == Role.STUDENT) attempts.checkDevice(profile.id(), input.device());
                    session.device = input.device();
                    session.profile = profile;
                    Session previous = online.put(session.profile.id(), session);
                    if (previous != null) notifyReplaced(previous);
                    yield request.ok("登录成功。", session.profile);
                }
                case LOGOUT -> {
                    logout(session);
                    yield request.ok("已退出登录。", null);
                }
                case PROFILE -> session.profile == null ? request.error("请先登录。")
                        : request.ok("当前身份", session.profile);
                case CLASS_LIST -> {
                    if (session.profile == null || session.profile.role() != Role.TEACHER) {
                        yield request.error("仅教师可查询班级。");
                    }
                    var classes = accounts.classes();
                    // 每个班名最多 64 个字符，限制单次返回量以适应 64 KiB 的对象帧。
                    if (classes.size() > 256) yield request.error("班级过多，无法一次展示全部班级。");
                    yield request.ok("可选班级", new Classes(classes.toArray(String[]::new)));
                }
                case REPLACED, RESPONSE -> request.error("不支持的请求类型。");
                default -> business(session, request);
            };
        } catch (BusinessException e) {
            return request.error(e.getMessage());
        } catch (RuntimeException e) {
            System.err.printf("请求 %d 处理失败 (%s)%n", request.requestId(), e.getClass().getSimpleName());
            return request.temporaryError();
        }
    }

    private Message business(Session session, Message request) {
        Profile user = session.profile;
        if (user == null) return request.error("请先登录。");
        long actor = user.id();
        if (request.type() == Type.EXAMS) return request.ok("我的考试", exams.list(user));
        if (request.type() == Type.REVIEW) {
            return request.ok("查卷", results.review(user, data(request, Review.class)));
        }
        if (user.role() == Role.STUDENT) {
            return switch (request.type()) {
                case RECEIPT, WAIT_ROOM -> {
                    long exam = data(request, Id.class).id();
                    Receipt receipt = submissions.receipt(actor, exam);
                    if (receipt != null) yield request.ok("已交卷", receipt);
                    if (request.type() == Type.RECEIPT) yield request.error("暂无交卷回执。");
                    yield request.ok("身份已核验", exams.room(actor, exam, false));
                }
                case SUBMIT -> request.ok("已交卷",
                        submissions.submit(actor, session.exam, session.device, data(request, Submit.class)));
                case ENTER -> {
                    long exam = data(request, Id.class).id();
                    var sheet = attempts.enter(actor, exam, session.device);
                    session.exam = exam;
                    yield request.ok("已入场", sheet);
                }
                case SHEET_PAGE -> request.ok("答卷", attempts.more(actor, session.exam, session.device, data(request, Page.class)));
                case SAVE_ANSWER -> request.ok("已确认", attempts.save(actor, session.exam, session.device, data(request, Answer.class)));
                default -> request.error("仅教师可执行该操作。");
            };
        }
        return switch (request.type()) {
            case STATS -> {
                var page = data(request, Monitor.class);
                yield request.ok("成绩统计", results.stats(actor, page.exam(), page.offset()));
            }
            case RELEASE -> {
                results.release(actor, data(request, Id.class).id());
                yield request.ok("成绩已统一发布。", null);
            }
            case MONITOR -> request.ok("监考", attempts.monitor(actor, data(request, Monitor.class), online::containsKey));
            case COURSES -> {
                var names = bank.courses();
                if (names.size() > 256) yield request.error("课程过多，无法一次显示。");
                yield request.ok("课程", new Classes(names.toArray(String[]::new)));
            }
            case SEARCH -> request.ok("查询成功", bank.search(actor, data(request, Search.class)));
            case QUESTION -> request.ok("题目详情", bank.get(actor, data(request, Id.class).id()));
            case CREATE_QUESTION, EDIT_QUESTION -> {
                long id = bank.save(actor, data(request, Question.class), request.type() == Type.CREATE_QUESTION);
                yield request.ok("试题已保存，编号 " + id, new Id(id));
            }
            case DELETE_QUESTION, SET_ENABLED -> {
                bank.change(actor, data(request, Change.class), request.type() == Type.DELETE_QUESTION);
                yield request.ok("试题状态已更新。", null);
            }
            case ARCHIVE -> {
                exams.archive(actor, data(request, Id.class).id());
                yield request.ok("考试已归档，可继续查阅成绩。", null);
            }
            case HISTORY -> request.ok("变更记录", exams.history(actor, data(request, Id.class).id()));
            case OPTIMIZE -> {
                session.candidate = exams.optimize(actor, session.candidate);
                yield request.ok("已保留较优卷", session.candidate.page(0));
            }
            case GENERATE -> {
                session.candidate = null;
                session.candidate = exams.generate(actor, data(request, Rules.class));
                yield request.ok("已生成候选卷", session.candidate.page(0));
            }
            case PREVIEW_PAGE -> {
                if (session.candidate == null) yield request.error("请先组卷。");
                yield request.ok("试卷预览", session.candidate.page(data(request, Id.class).id()));
            }
            case SAVE_DRAFT -> {
                long id = exams.save(actor, session.candidate, data(request, Text.class).value());
                session.candidate = null;
                yield request.ok("草稿已保存，场次编号 " + id, new Id(id));
            }
            case CHECK_ROSTER -> {
                session.confirmation = null;
                session.confirmation = exams.check(actor, data(request, Plan.class));
                yield request.ok("请核对名单", session.confirmation.preview(0));
            }
            case ROSTER_PAGE -> {
                if (session.confirmation == null) yield request.error("请先生成考试名单。");
                yield request.ok("考试名单", session.confirmation.preview(data(request, Id.class).id()));
            }
            case PUBLISH -> {
                long id = data(request, Id.class).id();
                int version = exams.publish(actor, session.confirmation, id);
                session.confirmation = null;
                yield request.ok("发布成功，场次 #" + id + "，试卷版本 " + version + "，试卷和名单已冻结。", null);
            }
            case CANCEL -> {
                exams.cancel(actor, data(request, Cancel.class));
                yield request.ok("考试已取消。", null);
            }
            default -> request.error("不支持的请求类型。");
        };
    }

    private static <T extends Payload> T data(Message request, Class<T> type) {
        if (!type.isInstance(request.data())) throw new BusinessException("请求数据与操作不匹配。");
        return type.cast(request.data());
    }

    private void notifyReplaced(Session previous) {
        try (var channel = previous.channel) {
            channel.send(Message.replaced());
        } catch (IOException ignored) {
            // 对端已经离线，映射已由新会话接管。
        }
    }
}
