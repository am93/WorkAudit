package org.brlog.workaudit.logic;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Bidirectional identity map between the workbench's editor reference and its part (the property notification carries
 * the part, the close notification may only carry the reference whose part is already gone). Bounded. Generic so that it
 * has no Eclipse dependency. Not thread-safe by itself: used on the UI thread; the methods are synchronized anyway
 * because the dirty notification may arrive from another thread.
 */
public final class EditorRegistry<R, P> {
    public static final int MAX = 4096;

    private final Map<R, P> partOfRef = new IdentityHashMap<>();
    private final Map<P, R> refOfPart = new IdentityHashMap<>();
    private final int max;
    private long rejected;

    public EditorRegistry() {
        this(MAX);
    }

    public EditorRegistry(int max) {
        this.max = max;
    }

    /** @return true when the pair was added now; false when it is already known or the bound is reached */
    public synchronized boolean attach(R ref, P part) {
        if (partOfRef.containsKey(ref)) {
            return false;
        }
        if (partOfRef.size() >= max) {
            rejected++;
            return false;
        }
        partOfRef.put(ref, part);
        refOfPart.put(part, ref);
        return true;
    }

    /** @return the part that was registered for {@code ref}, or null when it was not known */
    public synchronized P detach(R ref) {
        P part = partOfRef.remove(ref);
        if (part != null) {
            refOfPart.remove(part);
        }
        return part;
    }

    public synchronized R refOf(P part) {
        return refOfPart.get(part);
    }

    public synchronized P partOf(R ref) {
        return partOfRef.get(ref);
    }

    public synchronized boolean contains(R ref) {
        return partOfRef.containsKey(ref);
    }

    public synchronized int size() {
        return partOfRef.size();
    }

    public synchronized long rejected() {
        return rejected;
    }

    /** Removes everything and returns the references that were registered. */
    public synchronized java.util.List<R> clear() {
        java.util.List<R> all = new java.util.ArrayList<>(partOfRef.keySet());
        partOfRef.clear();
        refOfPart.clear();
        return all;
    }
}
