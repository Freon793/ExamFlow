package examflow.server.net;

import examflow.common.Message;
import examflow.common.ObjectChannel;
import examflow.server.service.*;
import examflow.server.dao.Database;
import java.time.Clock;

import java.io.IOException;
import java.net.*;
import java.util.Set;
import java.util.concurrent.*;

public final class ExamServer implements AutoCloseable {
    private final Dispatcher dispatcher;
    private final ExamService exams;
    private final ServerSocket listener;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final ExecutorService readers = new ThreadPoolExecutor(0, 32, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>());
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final ScheduledExecutorService collector = Executors.newSingleThreadScheduledExecutor();
    private final Thread acceptor;

    public ExamServer(String host, int port, Database database) throws IOException {
        var tx = new Transactions(database);
        exams = new ExamService(tx, new RandomPaperGenerator(), Clock.systemUTC());
        dispatcher = new Dispatcher(new AccountService(database), new BankService(tx), exams,
                new AttemptService(tx, Clock.systemUTC()));
        listener = new ServerSocket(port, 32, InetAddress.getByName(host));
        acceptor = new Thread(this::accept, "exam-accept");
        dispatcher.collectDue();
        collector.scheduleWithFixedDelay(dispatcher::collectDue, 1, 1, TimeUnit.SECONDS);
        acceptor.start();
    }

    public boolean hasActiveExam() { return exams.hasActiveExam(); }
    public int port() { return listener.getLocalPort(); }
    public int connections() { return sockets.size(); }
    public int online() { return dispatcher.onlineCount(); }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket socket = listener.accept();
                sockets.add(socket);
                try {
                    readers.execute(() -> serve(socket));
                } catch (RejectedExecutionException e) {
                    sockets.remove(socket);
                    socket.close();
                }
            } catch (IOException e) {
                if (!listener.isClosed()) System.err.println("接收连接失败。");
            }
        }
    }

    private void serve(Socket socket) {
        try (socket) {
            socket.setSoTimeout(30_000);
            var channel = new ObjectChannel(socket);
            var session = new Dispatcher.Session(channel);
            try {
                while (!socket.isClosed()) {
                    Message request = channel.receive();
                    // 每个连接至多一个在途业务，保证登录、查询、退出按发送顺序执行。
                    Message reply = workers.submit(() -> dispatcher.handle(session, request)).get();
                    channel.send(reply);
                }
            } finally {
                dispatcher.logout(session);
            }
        } catch (IOException ignored) {
            // 退出、超时、格式错误只关闭当前连接。
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | RejectedExecutionException e) {
            if (!listener.isClosed()) System.err.println("连接任务异常。");
        } finally {
            sockets.remove(socket);
        }
    }

    @Override public void close() throws IOException {
        listener.close();
        collector.shutdown();
        try {
            acceptor.join();
            for (Socket socket : sockets) socket.close();
            readers.shutdown();
            workers.shutdown();
            collector.awaitTermination(10, TimeUnit.SECONDS);
            workers.awaitTermination(10, TimeUnit.SECONDS);
            readers.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            collector.shutdownNow();
            readers.shutdownNow();
            workers.shutdownNow();
        }
    }
}
