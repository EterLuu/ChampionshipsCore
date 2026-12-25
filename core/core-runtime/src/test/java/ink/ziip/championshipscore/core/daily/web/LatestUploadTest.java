package ink.ziip.championshipscore.core.daily.web;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class LatestUploadTest {
    @Test
    void inFlightUploadRetainsOnlyLatestSuccessor() {
        var lane = new LatestUpload();
        var sent = new ArrayList<Integer>();
        var queue = new ArrayDeque<Runnable>();
        lane.offer(
                queue::add,
                () -> {
                    sent.add(1);
                    lane.offer(queue::add, () -> sent.add(2));
                    lane.offer(queue::add, () -> sent.add(3));
                });
        queue.remove().run();
        assertTrue(queue.isEmpty());
        assertEquals(List.of(1, 3), sent);
    }
}
