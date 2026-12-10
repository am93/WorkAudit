package org.brlog.workaudit.logic;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.brlog.workaudit.model.EntityRef;
import org.brlog.workaudit.parse.TooltipParser;

/**
 * Small bounded LRU keyed by tooltip string (same idea as the SafetyLight cache). A save of an entity that was saved
 * before does no parsing; negative results are cached too. Thread-safe.
 */
public final class TooltipCache {
    public static final int DEFAULT_CAPACITY = 256;

    private final Map<String, Optional<EntityRef>> map;
    private long hits;
    private long parses;

    public TooltipCache(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity");
        }
        this.map = new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Optional<EntityRef>> eldest) {
                return size() > capacity;
            }
        };
    }

    /** Cached parse; a null tooltip gives empty and is not cached. */
    public synchronized Optional<EntityRef> parse(String tooltip) {
        if (tooltip == null) {
            return Optional.empty();
        }
        Optional<EntityRef> hit = map.get(tooltip);
        if (hit != null) {
            hits++;
            return hit;
        }
        parses++;
        Optional<EntityRef> r = TooltipParser.parse(tooltip);
        map.put(tooltip, r);
        return r;
    }

    public synchronized int size() {
        return map.size();
    }

    public synchronized long hits() {
        return hits;
    }

    public synchronized long parses() {
        return parses;
    }

    public synchronized void clear() {
        map.clear();
    }
}
