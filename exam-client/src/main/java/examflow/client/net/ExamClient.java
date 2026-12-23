package examflow.client.net;

import examflow.common.Message;
import examflow.common.Message.*;
import examflow.common.ObjectChannel;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class ExamClient implements AutoCloseable {
    private final ObjectChannel channel;
    private final AtomicLong sequence = new AtomicLong();
    private final ConcurrentHashMap<Long, CompletableFuture<Message>> pending = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final Consumer<String> notice;
    private volatile boolean closed;
    private volatile boolean replaced;

    public ExamClient(String host, int port, Consumer<String> notice) throws IOException {
        this.notice = notice;
        var socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), 3000);
            socket.setSoTimeout(25_000);
            channel = new ObjectChannel(socket);
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }
        timer.scheduleWithFixedDelay(this::heartbeat, 8, 8, TimeUnit.SECONDS);
        new Thread(this::receive, "exam-receive").start();
    }

    public boolean replaced() {
        return replaced;
    }

    public boolean connected() {
        return !closed;
    }

    public Message request(Type type, Payload data) throws IOException {
        long id = sequence.incrementAndGet();
        var future = new CompletableFuture<Message>();
        pending.put(id, future);
        try {
            if (closed) throw new IOException("连接已关闭");
            channel.send(Message.request(id, type, data));
            return future.get(12, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("等待已中断", e);
        } catch (ExecutionException | TimeoutException e) {
            close();
            throw new IOException("未收到服务端确认", e);
        } finally {
            pending.remove(id);
        }
    }

    private void receive() {
        try {
            while (!closed) {
                Message message = channel.receive();
                if (message.type() == Type.REPLACED) {
                    replaced = true;
                    notice.accept(message.message());
                    return;
                }
                if (message.type() != Type.RESPONSE) throw new IOException("无效响应");
                var future = pending.get(message.requestId());
                if (future != null) future.complete(message);
            }
        } catch (IOException e) {
            if (!closed) notice.accept("连接已断开，答题时可继续暂存，输入 Q 后重连。");
        } finally {
            close();
        }
    }

    private void heartbeat() {
        try {
            request(Type.HEARTBEAT, null);
        } catch (IOException e) {
            close();
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        timer.shutdownNow();
        try {
            channel.close();
        } catch (IOException ignored) {
            // 连接已断开，仍须唤醒正在等待的菜单线程。
        }
        pending.values().forEach(future -> future.completeExceptionally(new IOException("连接已关闭")));
    }
}
