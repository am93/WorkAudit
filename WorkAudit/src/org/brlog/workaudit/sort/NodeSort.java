package org.brlog.workaudit.sort;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import org.brlog.workaudit.model.Node;

/**
 * Comparators for the six orderings. All are total and deterministic: ties are broken by the case-insensitive name
 * (ascending, or descending for {@code NAME_DESC}) and then by the exact name.
 */
public final class NodeSort {
    private static final Comparator<Node> BY_NAME = (a, b) -> {
        int c = a.name().toLowerCase(Locale.ROOT).compareTo(b.name().toLowerCase(Locale.ROOT));
        return c != 0 ? c : a.name().compareTo(b.name());
    };

    private NodeSort() {
    }

    public static Comparator<Node> comparator(SortOrder order) {
        switch (order == null ? SortOrder.DEFAULT : order) {
        case NAME_DESC:
            return BY_NAME.reversed();
        case FIRST_EDIT_OLDEST:
            return Comparator.comparingLong(Node::firstEdit).thenComparing(BY_NAME);
        case FIRST_EDIT_NEWEST:
            return Comparator.comparingLong(Node::firstEdit).reversed().thenComparing(BY_NAME);
        case LAST_EDIT_OLDEST:
            return Comparator.comparingLong(Node::lastEdit).thenComparing(BY_NAME);
        case LAST_EDIT_NEWEST:
            return Comparator.comparingLong(Node::lastEdit).reversed().thenComparing(BY_NAME);
        case NAME_ASC:
        default:
            return BY_NAME;
        }
    }

    /** @return a new sorted list; the input is not modified */
    public static List<Node> sorted(Collection<Node> nodes, SortOrder order) {
        List<Node> l = new ArrayList<>(nodes);
        l.sort(comparator(order));
        return l;
    }
}
