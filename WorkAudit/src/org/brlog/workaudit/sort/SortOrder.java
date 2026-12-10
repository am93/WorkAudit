package org.brlog.workaudit.sort;

/** The orderings offered by the view's sort menu; applied at every level of the tree. */
public enum SortOrder {
    NAME_ASC("Name (A-Z)"),
    NAME_DESC("Name (Z-A)"),
    /** by first edit, oldest first */
    FIRST_EDIT_OLDEST("First edit, oldest first"),
    /** by first edit, newest first */
    FIRST_EDIT_NEWEST("First edit, newest first"),
    /** by last edit, oldest first */
    LAST_EDIT_OLDEST("Last edit, oldest first"),
    /** by last edit, newest first */
    LAST_EDIT_NEWEST("Last edit, newest first");

    public static final SortOrder DEFAULT = NAME_ASC;

    private final String label;

    SortOrder(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** @return the order named {@code name} (as returned by {@code name()}), or {@link #DEFAULT} */
    public static SortOrder parse(String name) {
        if (name != null) {
            for (SortOrder o : values()) {
                if (o.name().equals(name.trim())) {
                    return o;
                }
            }
        }
        return DEFAULT;
    }
}
