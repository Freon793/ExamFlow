package examflow.client.dao;

import examflow.common.ExamData.Kind;
import examflow.common.Taking.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AnswerStoreTest {
    @TempDir Path dir;
    Item item = new Item(1, 1, Kind.JUDGE, 4, "示例", new String[0], "", 3);

    private AnswerStore open(int session) throws Exception {
        return new AnswerStore(dir, 7, 9, new Sheet(8, session, 1, 1, new Item[]{item}), List.of(item));
    }

    @Test void lateAckCannotDropNewerLocalEdit() throws Exception {
        var store = open(1);
        store.edit(item, "0");
        store.edit(item, "1");
        store.confirm(new Ack(1, 4, "0", false));
        var restored = open(2);
        assertEquals(List.of(new Answer(8, 2, 1, 5, "1")), restored.queue());
        restored.edit(item, "");
        assertEquals(6, open(3).queue().get(0).revision());
        restored.confirm(new Ack(1, 6, "", false));
        assertTrue(open(4).queue().isEmpty());
    }

    @Test void badCacheFallsBackToConfirmedData() throws Exception {
        Files.writeString(dir.resolve("7-9-8.properties"), "broken");
        var store = open(1);
        assertTrue(store.conflict());
        assertTrue(store.queue().isEmpty());
    }
}
