package examflow.client;

import examflow.client.view.ClientView;

import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public final class ClientMain {
    public static void main(String[] args) {
        Path path = Path.of(args.length == 0 ? "config/client.properties" : args[0]);
        Properties config = new Properties();
        try (var reader = Files.newBufferedReader(path)) {
            config.load(reader);
            new ClientView().run(config.getProperty("host"), Integer.parseInt(config.getProperty("port")));
        } catch (EOFException e) {
            System.out.println("已退出。");
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("请检查客户端配置和终端输入 " + path);
            System.exit(1);
        }
    }
}
