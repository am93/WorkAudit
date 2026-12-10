package org.brlog.workaudit.model;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One node of the day tree (server, package or entity). Only the first and last edit time (epoch millis) is kept; a
 * node's times are the minimum / maximum of its children, maintained on every update. Not thread-safe: owned by a
 * {@link DayRecord}, which is guarded by its owner.
 */
public final class Node {
    /** Level of the tree. */
    public enum Kind {
        SERVER, PACKAGE, ENTITY
    }

    private final Kind kind;
    private final String name;
    private final Map<String, Node> children;
    private long first = Long.MAX_VALUE;
    private long last = Long.MIN_VALUE;
    private EntityType type = EntityType.UNKNOWN;

    Node(Kind kind, String name) {
        this.kind = kind;
        this.name = name;
        this.children = kind == Kind.ENTITY ? null : new LinkedHashMap<>();
    }

    public Kind kind() {
        return kind;
    }

    public String name() {
        return name;
    }

    /** Epoch millis of the first recorded edit below (or at) this node. */
    public long firstEdit() {
        return first;
    }

    /** Epoch millis of the last recorded edit below (or at) this node. */
    public long lastEdit() {
        return last;
    }

    /** Entity type; {@link EntityType#UNKNOWN} for server and package nodes. */
    public EntityType type() {
        return type;
    }

    /** Child nodes in insertion order (empty for an entity). */
    public Collection<Node> children() {
        return children == null ? Collections.emptyList() : Collections.unmodifiableCollection(children.values());
    }

    public int childCount() {
        return children == null ? 0 : children.size();
    }

    public Node child(String childName) {
        return children == null ? null : children.get(childName);
    }

    Node getOrCreate(String childName, Kind childKind) {
        return children.computeIfAbsent(childName, n -> new Node(childKind, n));
    }

    /** Pure min/max update, so a clock that steps backwards cannot make {@code first} exceed {@code last}. */
    void extend(long first, long last) {
        if (first < this.first) {
            this.first = first;
        }
        if (last > this.last) {
            this.last = last;
        }
    }

    void setType(EntityType t) {
        if (t != null && !t.isUnknown()) {
            this.type = t;
        }
    }
}
