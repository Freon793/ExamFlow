package examflow.client.net;

import examflow.common.Message;
import examflow.common.Message.Type;
import examflow.common.ObjectChannel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class ExamClientTest {
    @Test void outOfOrderRepliesAndReplacementNotice() throws Exception {
        var notification = new CompletableFuture<String>();
        var threads = Executors.newFixedThreadPool(2);
        try (var listener = new ServerSocket(0);
             var client = new ExamClient("127.0.0.1", listener.getLocalPort(), notification::complete);
             var peer = new ObjectChannel(listener.accept())) {
            var a = threads.submit(() -> client.request(Type.PROFILE, null));
            var b = threads.submit(() -> client.request(Type.HEARTBEAT, null));
            Message first = peer.receive();
            Message second = peer.receive();
            peer.send(second.ok(second.type().name(), null));
            peer.send(first.ok(first.type().name(), null));
            assertEquals("PROFILE", a.get(3, TimeUnit.SECONDS).message());
            assertEquals("HEARTBEAT", b.get(3, TimeUnit.SECONDS).message());
            peer.send(Message.replaced());
            assertEquals(Message.replaced().message(), notification.get(3, TimeUnit.SECONDS));
            assertTrue(client.replaced());
        } finally {
            threads.shutdownNow();
        }
    }

    @Test void disconnectWakesPendingRequest() throws Exception {
        var thread = Executors.newSingleThreadExecutor();
        try (var listener = new ServerSocket(0);
             var client = new ExamClient("127.0.0.1", listener.getLocalPort(), text -> {})) {
            var response = thread.submit(() -> client.request(Type.PROFILE, null));
            try (var peer = new ObjectChannel(listener.accept())) {
                peer.receive();
            }
            var error = assertThrows(ExecutionException.class, () -> response.get(3, TimeUnit.SECONDS));
            assertInstanceOf(IOException.class, error.getCause());
            assertFalse(client.replaced());
        } finally {
            thread.shutdownNow();
        }
    }
}
