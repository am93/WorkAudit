package org.brlog.workaudit.model;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * All edits of one calendar day (local date in {@link #zone()}): a tree server -> package -> entity with the first and
 * last edit time per node. Bounded: at most {@link #MAX_ENTITIES} entities and {@link #MAX_SERVERS} servers; at the cap
 * known entities are still updated, new ones are dropped. Not thread-safe.
 */
public final class DayRecord {
    public static final int MAX_ENTITIES = 5000;
    public static final int MAX_SERVERS = 200;

    /** Result of {@link #record}. */
    public enum Outcome {
        RECORDED, DROPPED_CAP
    }

    private final LocalDate date;
    private final ZoneId zone;
    private final Map<String, Node> servers = new LinkedHashMap<>();
    private int entityCount;

    public DayRecord(LocalDate date, ZoneId zone) {
        if (date == null || zone == null) {
            throw new IllegalArgumentException("date and zone are required");
        }
        this.date = date;
        this.zone = zone;
    }

    public LocalDate date() {
        return date;
    }

    public ZoneId zone() {
        return zone;
    }

    public int entityCount() {
        return entityCount;
    }

    public boolean isEmpty() {
        return entityCount == 0;
    }

    public Collection<Node> servers() {
        return Collections.unmodifiableCollection(servers.values());
    }

    public Node server(String name) {
        return servers.get(name);
    }

    /** Records one save: the entity's first/last (and the ancestors') are extended with {@code epochMillis}. */
    public Outcome record(EntityRef ref, EntityType type, long epochMillis) {
        return record(ref, type, epochMillis, epochMillis);
    }

    /** Merges an entity with a known first/last (loading a file, merging a stored day). */
    public Outcome record(EntityRef ref, EntityType type, long first, long last) {
        Node server = servers.get(ref.server());
        Node pkg = server == null ? null : server.child(ref.pkg());
        Node entity = pkg == null ? null : pkg.child(ref.entity());
        if (entity == null) {
            if (entityCount >= MAX_ENTITIES || (server == null && servers.size() >= MAX_SERVERS)) {
                return Outcome.DROPPED_CAP;
            }
            if (server == null) {
                server = new Node(Node.Kind.SERVER, ref.server());
                servers.put(ref.server(), server);
            }
            if (pkg == null) {
                pkg = server.getOrCreate(ref.pkg(), Node.Kind.PACKAGE);
            }
            entity = pkg.getOrCreate(ref.entity(), Node.Kind.ENTITY);
            entityCount++;
        }
        long lo = Math.min(first, last);
        long hi = Math.max(first, last);
        entity.extend(lo, hi);
        entity.setType(type);
        pkg.extend(lo, hi);
        server.extend(lo, hi);
        return Outcome.RECORDED;
    }

    /** Merges all entities of {@code other} into this record; returns the number dropped by the caps. */
    public int merge(DayRecord other) {
        int[] dropped = new int[1];
        other.forEachEntity((ref, node) -> {
            if (record(ref, node.type(), node.firstEdit(), node.lastEdit()) == Outcome.DROPPED_CAP) {
                dropped[0]++;
            }
        });
        return dropped[0];
    }

    /** Earliest first edit of the day, or {@code Long.MAX_VALUE} when empty. */
    public long firstEdit() {
        long m = Long.MAX_VALUE;
        for (Node s : servers.values()) {
            m = Math.min(m, s.firstEdit());
        }
        return m;
    }

    /** Latest last edit of the day, or {@code Long.MIN_VALUE} when empty. */
    public long lastEdit() {
        long m = Long.MIN_VALUE;
        for (Node s : servers.values()) {
            m = Math.max(m, s.lastEdit());
        }
        return m;
    }

    @FunctionalInterface
    public interface EntityVisitor {
        void visit(EntityRef ref, Node entity);
    }

    /** Visits all entities in insertion order. */
    public void forEachEntity(EntityVisitor v) {
        for (Node s : servers.values()) {
            for (Node p : s.children()) {
                for (Node e : p.children()) {
                    v.visit(new EntityRef(s.name(), p.name(), e.name()), e);
                }
            }
        }
    }

    /** Deep copy (the live record is owned by the recorder; views and writers get copies). */
    public DayRecord copy() {
        DayRecord c = new DayRecord(date, zone);
        forEachEntity((ref, n) -> c.record(ref, n.type(), n.firstEdit(), n.lastEdit()));
        return c;
    }

    /** Convenience for tests and views: applies {@code c} to every server node. */
    public void forEachServer(Consumer<Node> c) {
        servers.values().forEach(c);
    }
}
