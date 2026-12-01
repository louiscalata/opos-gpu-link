package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

public final class NoteSaveQueueTest {
    public static void main(String[] args) {
        List<String> scheduled = new ArrayList<>();
        List<Long> delays = new ArrayList<>();
        NoteSaveQueue<String> queue = new NoteSaveQueue<>(350, (value, delay) -> {
            scheduled.add(value);
            delays.add(delay);
        });
        long first = queue.enqueue("one");
        long second = queue.enqueue("two");
        check(!queue.isLatest(first));
        check(queue.isLatest(second));
        equal("one", scheduled.get(0));
        equal("two", scheduled.get(1));
        equal(350L, delays.get(0));
        equal(350L, delays.get(1));
        List<String> writes = new ArrayList<>();
        writes.add(scheduled.get(0));
        writes.add(scheduled.get(1));
        equal("one", writes.get(0));
        equal("two", writes.get(1));
        System.out.println("NoteSaveQueueTest: OK");
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
