package examflow.client.dao;

import examflow.common.Taking;
import examflow.common.Taking.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** 只保存待确认的显示答案，不保存试题、标准答案或登录口令。 */
public final class AnswerStore {
    private final Path file;
    private final Map<Long, Answer> pending = new LinkedHashMap<>();
    private final Map<Long, Item> questions = new LinkedHashMap<>();
    private final long attempt;
    private final int session;
    private boolean conflict;

    public static Path root() {
        return Path.of(System.getProperty("examflow.home", ".examflow"));
    }

    public static void clear(long user, long exam, long attempt) throws IOException {
        Files.deleteIfExists(root().resolve(user + "-" + exam + "-" + attempt + ".properties"));
    }

    public static String device() throws IOException {
        Files.createDirectories(root());
        Path path = root().resolve("device");
        if (!Files.exists(path)) {
            try {
                Files.writeString(path, UUID.randomUUID().toString(), StandardOpenOption.CREATE_NEW);
            } catch (FileAlreadyExistsException ignored) {
                // 同一目录下的两个客户端可能同时首次启动。
            }
        }
        return Files.readString(path).strip();
    }

    public AnswerStore(Path root, long user, long exam, Sheet sheet, List<Item> items) throws IOException {
        attempt = sheet.attempt();
        session = sheet.session();
        Files.createDirectories(root);
        file = root.resolve(user + "-" + exam + "-" + attempt + ".properties");
        for (Item item : items) questions.put(item.id(), item);
        if (Files.exists(file)) {
            Properties saved = new Properties();
            try (var reader = Files.newBufferedReader(file)) {
                saved.load(reader);
                if (Long.parseLong(saved.getProperty("attempt")) != attempt
                        || Integer.parseInt(saved.getProperty("session")) > session) {
                    throw new IllegalArgumentException();
                }
                for (Item item : items) {
                    String raw = saved.getProperty("item." + item.id());
                    if (raw == null) continue;
                    String[] pair = raw.split(":", -1);
                    int revision = Integer.parseInt(pair[0]);
                    if (pair.length != 2 || revision <= 0 || !Taking.valid(item.kind(), pair[1])) {
                        throw new IllegalArgumentException();
                    }
                    if (revision > item.revision()) {
                        pending.put(item.id(), new Answer(attempt, session, item.id(), revision, pair[1]));
                    } else if (revision == item.revision() && !pair[1].equals(item.answer())) conflict = true;
                }
            } catch (IllegalArgumentException e) {
                pending.clear();
                conflict = true;
                Files.move(file, file.resolveSibling(file.getFileName() + ".bad-" + System.nanoTime()));
            }
        }
    }

    public synchronized String value(Item item) {
        Answer local = pending.get(item.id());
        return local == null ? questions.get(item.id()).answer() : local.value();
    }

    public synchronized List<Answer> queue() {
        return List.copyOf(pending.values());
    }

    public synchronized boolean conflict() { return conflict; }

    public synchronized void edit(Item item, String value) throws IOException {
        Answer old = pending.get(item.id());
        int current = old == null ? questions.get(item.id()).revision() : old.revision();
        pending.put(item.id(), new Answer(attempt, session, item.id(), current + 1, value));
        try {
            flush();
        } catch (IOException e) {
            if (old == null) pending.remove(item.id());
            else pending.put(item.id(), old);
            throw e;
        }
    }

    public synchronized void confirm(Ack ack) throws IOException {
        Item item = questions.get(ack.item());
        if (item == null || item.revision() > ack.revision()) return;
        questions.put(item.id(), new Item(item.id(), item.number(), item.kind(), item.points(),
                item.stem(), item.options(), ack.value(), ack.revision()));
        Answer local = pending.get(item.id());
        if (local != null && local.revision() <= ack.revision()) {
            pending.remove(item.id());
            conflict |= ack.conflict();
            flush();
        }
    }

    private void flush() throws IOException {
        Properties data = new Properties();
        data.setProperty("attempt", Long.toString(attempt));
        data.setProperty("session", Integer.toString(session));
        for (Answer answer : pending.values()) {
            data.setProperty("item." + answer.item(), answer.revision() + ":" + answer.value());
        }
        Path tmp = Files.createTempFile(file.getParent(), "answer-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(tmp)) { data.store(writer, null); }
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
