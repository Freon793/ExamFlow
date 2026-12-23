package examflow.server;

import examflow.server.dao.Database;
import examflow.server.net.ExamServer;
import examflow.server.service.AccountService;
import examflow.server.service.BankService;
import examflow.server.service.Transactions;
import examflow.server.view.AdminView;

import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public final class ServerMain {
    public static void main(String[] args) {
        Path path = Path.of(args.length == 0 ? "config/server.local.properties" : args[0]);
        Properties config = new Properties();
        try (var reader = Files.newBufferedReader(path)) {
            config.load(reader);
            var db = new Database(config);
            var accounts = new AccountService(db);
            db.checkSchema();
            var bank = new BankService(new Transactions(db));
            bank.courses();
            String host = config.getProperty("host", "127.0.0.1");
            int port = Integer.parseInt(config.getProperty("port", "19054"));
            try (var server = new ExamServer(host, port, db)) {
                System.out.printf("ExamFlow 已启动 %s:%d%n", host, server.port());
                new AdminView(server, accounts, bank).run();
            }
        } catch (EOFException e) {
            System.out.println("控制台已关闭，服务结束。");
        } catch (IllegalStateException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        } catch (IOException | java.sql.SQLException | RuntimeException e) {
            System.err.printf("服务异常 (%s)，请检查配置文件 %s、数据库表和监听端口。%n",
                    e.getClass().getSimpleName(), path);
            System.exit(1);
        }
    }
}
