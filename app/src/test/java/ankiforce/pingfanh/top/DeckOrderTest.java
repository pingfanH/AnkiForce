package ankiforce.pingfanh.top;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class DeckOrderTest {
    private final List<Long> chosen = List.of(2L, 3L, 5L);
    private final Map<Long, String> names = Map.of(
            1L, "Garden", 2L, "Garden::Words", 3L, "Travel", 4L, "Garden::Words::Audio", 5L, "Gardens");

    @Test public void everyScheduledRoundIncludesEveryAvailableGroupInBlocks() {
        Map<Long, Integer> available = new HashMap<>(Map.of(2L, 100, 3L, 100, 5L, 100));
        for (int round = 0; round < 2; round++) {
            List<Long> queue = DeckOrder.allocate(DeckOrder.groups(chosen, names, false), available, 5);
            List<Long> actual = new ArrayList<>();
            while (!queue.isEmpty()) {
                DeckOrder.Draw<Long> next = DeckOrder.draw(queue, available, id -> id);
                actual.add(next.card());
                available.merge(next.card(), -1, Integer::sum);
                // A confirmed grade consumes one slot. Reopening or snoozing before then keeps this queue.
                queue = new ArrayList<>(next.remaining().subList(1, next.remaining().size()));
            }
            assertEquals(List.of(2L, 2L, 3L, 3L, 5L), actual);
        }
    }

    @Test public void eachDueGroupGetsASlotWhenMoreGroupsThanRequested() {
        assertEquals(chosen, DeckOrder.allocate(chosen, Map.of(2L, 3, 3L, 2, 5L, 1), 1));
        assertEquals(List.of(3L), DeckOrder.allocate(chosen, Map.of(3L, 1), 5));
    }

    @Test public void emptyGroupsAndOneCardGroupsLeaveSlotsForOtherGroups() {
        assertEquals(List.of(2L, 2L, 2L, 2L, 5L), DeckOrder.allocate(chosen, Map.of(2L, 100, 5L, 1), 5));
        assertTrue(DeckOrder.allocate(chosen, Map.of(), 5).isEmpty());
    }

    @Test public void depletedOrDeletedGroupsAreSkippedWithinTheSameRound() {
        var remaining = List.of(2L, 2L, 3L, 3L, 5L);
        var available = Map.of(3L, 12, 5L, 2);
        var draw = DeckOrder.draw(remaining, available, id -> id == 2L ? null : id);
        assertEquals(Long.valueOf(3L), draw.card());
        assertEquals(List.of(3L, 3L, 3L, 5L, 5L), draw.remaining());
        assertNull(DeckOrder.draw(remaining, available, id -> null).card());
    }

    @Test public void parentCoversChildrenAndRandomOrderStillUsesContiguousBlocks() {
        assertEquals(List.of(1L, 5L), DeckOrder.groups(List.of(4L, 8L, 2L, 1L, 5L), names, false));
        List<Long> order = DeckOrder.groups(chosen, names, true);
        assertEquals(Set.copyOf(chosen), new HashSet<>(order));
        List<Long> queue = DeckOrder.allocate(order, Map.of(2L, 5, 3L, 5, 5L, 5), 6);
        for (int i = 0; i < order.size(); i++)
            assertEquals(List.of(order.get(i), order.get(i)), queue.subList(i * 2, i * 2 + 2));
    }
}
