package examflow.server.net;

import examflow.common.Message;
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

        Session(ObjectChannel channel) {
            this.channel = channel;
        }
    }

    private final AccountService accounts;
    private final ConcurrentHashMap<Long, Session> online = new ConcurrentHashMap<>();

    Dispatcher(AccountService accounts) {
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
        }
    }

    Message handle(Session session, Message request) {
        try {
            if (request.requestId() <= 0 || request.success()) return request.error("无效的请求。");
            if (request.type() != Type.ACTIVATE && request.type() != Type.LOGIN && request.data() != null) {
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
                    session.profile = accounts.login(input);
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
                default -> request.error("不支持的请求类型。");
            };
        } catch (BusinessException e) {
            return request.error(e.getMessage());
        } catch (RuntimeException e) {
            System.err.printf("请求 %d 处理失败 (%s)%n", request.requestId(), e.getClass().getSimpleName());
            return request.error("服务暂时不可用，请稍后重试。");
        }
    }

    private void notifyReplaced(Session previous) {
        try (var channel = previous.channel) {
            channel.send(Message.replaced());
        } catch (IOException ignored) {
            // 对端已经离线，映射已由新会话接管。
        }
    }
}
