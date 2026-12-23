package examflow.common;

import java.io.*;
import java.net.Socket;
import java.util.Set;

/**
 * 同一条 TCP 连接上按“4 字节长度 + 一个独立的对象流”分帧。
 * 长度在分配内存前检查，过滤计数和对象引用表也不会随心跳不断累积。
 */
public final class ObjectChannel implements Closeable {
    static final int MAX_BYTES = 64 * 1024;
    private static final Set<Class<?>> ALLOWED = Set.of(
            Results.Filter.class, Results.Submit.class, Results.Receipt.class, Results.Review.class, Results.Details.class,
            Taking.Page.class, Taking.Answer.class, Taking.Ack.class, Taking.Sheet.class,
            Taking.Item.class, Taking.Item[].class, Taking.Monitor.class, Taking.Report.class, ExamData.Kind.class,
            Message.class, Message.Type.class, Message.Role.class, Enum.class,
            Message.Login.class, Message.Activation.class, Message.Profile.class,
            Message.Classes.class, String.class, String[].class,
            ExamData.Question.class, ExamData.Search.class, ExamData.Questions.class,
            ExamData.Change.class, ExamData.Id.class, ExamData.Text.class,
            ExamData.Rules.class, ExamData.Preview.class, ExamData.Plan.class,
            ExamData.Roster.class, ExamData.Cancel.class, ExamData.Exams.class,
            ExamData.Room.class, ExamData.Source.class,
            ExamData.Targets.class, ExamData.Quota.class, ExamData.Question[].class, ExamData.ExamInfo.class,
            ExamData.ExamInfo[].class);

    private final Socket socket;
    private final DataOutputStream output;
    private final DataInputStream input;

    public ObjectChannel(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true);
        output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
    }

    public synchronized void send(Message message) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var stream = new ObjectOutputStream(buffer)) {
            stream.writeObject(message);
        }
        if (buffer.size() > MAX_BYTES) throw new IOException("消息过长");
        output.writeInt(buffer.size());
        buffer.writeTo(output);
        output.flush();
    }

    /** 每条连接只能由一个线程调用。 */
    public Message receive() throws IOException {
        int length = input.readInt();
        if (length <= 0 || length > MAX_BYTES) throw new StreamCorruptedException("消息长度不合法");
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        try (var stream = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            stream.setObjectInputFilter(ObjectChannel::filter);
            if (stream.readObject() instanceof Message msg && msg.type() != null) return msg;
            throw new StreamCorruptedException("消息格式不合法");
        } catch (ClassNotFoundException e) {
            throw new InvalidObjectException("无法识别的对象");
        }
    }

    private static ObjectInputFilter.Status filter(ObjectInputFilter.FilterInfo info) {
        if (info.depth() > 8 || info.references() > 1024 || info.arrayLength() > 512) {
            return ObjectInputFilter.Status.REJECTED;
        }
        Class<?> type = info.serialClass();
        if (type == null) return ObjectInputFilter.Status.UNDECIDED;
        return ALLOWED.contains(type) ? ObjectInputFilter.Status.ALLOWED : ObjectInputFilter.Status.REJECTED;
    }

    @Override public void close() throws IOException {
        socket.close();
    }
}
