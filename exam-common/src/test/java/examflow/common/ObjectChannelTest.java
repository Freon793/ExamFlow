package examflow.common;

import org.junit.jupiter.api.Test;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class ObjectChannelTest {
    @Test void repeatedMessagesKeepTheirOwnIdsAndLimits() throws IOException {
        try (var listener = new ServerSocket(0);
             var sender = new ObjectChannel(new Socket("127.0.0.1", listener.getLocalPort()));
             var receiver = new ObjectChannel(listener.accept())) {
            for (int id = 1; id <= 300; id++) {
                Message request = Message.request(id, Message.Type.HEARTBEAT, null);
                sender.send(request);
                assertEquals(request, receiver.receive());
                receiver.send(request.ok("在线", null));
                assertEquals(id, sender.receive().requestId());
            }
        }
    }

    @Test void rejectsOversizeBeforeWaitingForBody() throws IOException {
        try (var listener = new ServerSocket(0);
             var sender = new Socket("127.0.0.1", listener.getLocalPort());
             var receiver = new ObjectChannel(listener.accept())) {
            new DataOutputStream(sender.getOutputStream()).writeInt(ObjectChannel.MAX_BYTES + 1);
            assertThrows(StreamCorruptedException.class, receiver::receive);
        }
    }

    @Test void rejectsUnexpectedObjectAndOversizedArray() throws IOException {
        for (Object invalid : new Object[]{new Date(), new String[513]}) {
            try (var listener = new ServerSocket(0);
                 var sender = new Socket("127.0.0.1", listener.getLocalPort());
                 var receiver = new ObjectChannel(listener.accept())) {
                var bytes = new ByteArrayOutputStream();
                new ObjectOutputStream(bytes).writeObject(invalid);
                var out = new DataOutputStream(sender.getOutputStream());
                out.writeInt(bytes.size());
                bytes.writeTo(out);
                assertThrows(InvalidClassException.class, receiver::receive);
            }
        }
    }
}
