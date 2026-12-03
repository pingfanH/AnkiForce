package ankiforce.pingfanh.top;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;

final class DeckOrder {
    static List<Long> groups(List<Long> chosen, Map<Long, String> names, boolean random) {
        Set<String> selected = new HashSet<>();
        for (long id : chosen) if (names.containsKey(id)) selected.add(names.get(id));
        List<Long> order = new ArrayList<>();
        for (long id : new LinkedHashSet<>(chosen)) {
            String name = names.get(id);
            if (name != null && !hasSelectedParent(name, selected)) order.add(id);
        }
        if (random) Collections.shuffle(order);
        return order;
    }

    // Allocate one slot per available group on each pass, then place each group's slots together.
    static List<Long> allocate(List<Long> order, Map<Long, Integer> available, int requested) {
        Map<Long, Integer> assigned = new LinkedHashMap<>();
        for (long id : order) if (available.getOrDefault(id, 0) > 0) assigned.put(id, 0);
        int left = Math.max(requested, assigned.size());
        boolean added = true;
        while (left > 0 && added) {
            added = false;
            for (Map.Entry<Long, Integer> entry : assigned.entrySet()) {
                int count = entry.getValue();
                if (count >= available.get(entry.getKey())) continue;
                entry.setValue(count + 1);
                added = true;
                if (--left == 0) break;
            }
        }
        List<Long> queue = new ArrayList<>();
        assigned.forEach((deck, count) -> queue.addAll(Collections.nCopies(count, deck)));
        return queue;
    }

    record Draw<T>(List<Long> remaining, T card) {}

    static <T> Draw<T> draw(List<Long> remaining, Map<Long, Integer> available, LongFunction<T> fetch) {
        while (!remaining.isEmpty()) {
            long deck = remaining.get(0);
            T card = fetch.apply(deck);
            if (card != null) return new Draw<>(remaining, card);
            // The scheduler is authoritative if the collection changed after allocation.
            Set<Long> later = new LinkedHashSet<>(remaining);
            later.remove(deck);
            remaining = allocate(new ArrayList<>(later), available, remaining.size());
        }
        return new Draw<>(remaining, null);
    }

    private static boolean hasSelectedParent(String name, Set<String> selected) {
        for (int i = name.indexOf("::"); i >= 0; i = name.indexOf("::", i + 2)) {
            if (selected.contains(name.substring(0, i))) return true;
        }
        return false;
    }
}
