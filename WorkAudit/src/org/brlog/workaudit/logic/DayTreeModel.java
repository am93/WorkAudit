package org.brlog.workaudit.logic;

import java.time.ZoneId;
import java.util.IdentityHashMap;
import java.util.Map;

import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.Node;
import org.brlog.workaudit.sort.NodeSort;
import org.brlog.workaudit.sort.SortOrder;

/**
 * Content of the tree for one immutable day snapshot: children are sorted lazily (only when a node is first expanded)
 * and cached until the order changes, so expanding a node costs O(k log k) once and repainting costs nothing. The same
 * order applies at every level. Pure; used by the JFace content provider on the UI thread.
 */
public final class DayTreeModel {
    private static final Object[] NONE = new Object[0];

    private final DayRecord day;
    private final boolean today;
    private SortOrder order;
    private Object[] roots;
    private final Map<Node, Object[]> sorted = new IdentityHashMap<>();
    private final Map<Node, Node> parents = new IdentityHashMap<>();
    /** Separator of {@link #pathOf} segments (never part of a recorded name: control characters are rejected). */
    public static final char SEP = '\u001f';

    public DayTreeModel(DayRecord day, boolean viewingToday, SortOrder order) {
        this.day = day;
        this.today = viewingToday;
        this.order = order == null ? SortOrder.DEFAULT : order;
    }

    public DayRecord day() {
        return day;
    }

    public boolean viewingToday() {
        return today;
    }

    public ZoneId zone() {
        return day.zone();
    }

    public SortOrder order() {
        return order;
    }

    public void setOrder(SortOrder o) {
        SortOrder n = o == null ? SortOrder.DEFAULT : o;
        if (n != order) {
            order = n;
            roots = null;
            sorted.clear();
            parents.clear();
        }
    }

    public boolean isEmpty() {
        return day.isEmpty();
    }

    public Object[] roots() {
        if (roots == null) {
            roots = NodeSort.sorted(day.servers(), order).toArray();
        }
        return roots;
    }

    public Object[] children(Node n) {
        if (n.kind() == Node.Kind.ENTITY || n.childCount() == 0) {
            return NONE;
        }
        return sorted.computeIfAbsent(n, k -> {
            Object[] a = NodeSort.sorted(k.children(), order).toArray();
            for (Object c : a) {
                parents.put((Node) c, k);
            }
            return a;
        });
    }

    /** Stable identity of a node across snapshots: names from the server down, joined by {@link #SEP}. */
    public String pathOf(Node n) {
        StringBuilder sb = new StringBuilder(n.name());
        for (Node p = parents.get(n); p != null; p = parents.get(p)) {
            sb.insert(0, SEP).insert(0, p.name());
        }
        return sb.toString();
    }

    /** The node of {@code path} in this snapshot, or null. */
    public Node find(String path) {
        String[] seg = path.split(String.valueOf(SEP), -1);
        Node cur = day.server(seg[0]);
        for (int i = 1; cur != null && i < seg.length; i++) {
            cur = cur.child(seg[i]);
        }
        return cur;
    }

    public boolean hasChildren(Node n) {
        return n.kind() != Node.Kind.ENTITY && n.childCount() > 0;
    }

    /** Number of nodes whose children were sorted so far (for tests: laziness). */
    public int sortedNodeCount() {
        return sorted.size();
    }
}
