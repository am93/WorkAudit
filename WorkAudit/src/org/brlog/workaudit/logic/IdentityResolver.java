package org.brlog.workaudit.logic;

import java.util.Optional;

import org.brlog.workaudit.model.EntityRef;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.settings.TypeMappingTable;
import org.brlog.workaudit.tracking.EditTracker;

/**
 * Turns the strings read from an editor at save time into an {@link EditTracker.Identity}: the entity from the editor
 * tooltip (fallback: the tooltip of the editor input), the type from the configurable mapping table (editor id, part
 * class, input class). Pure, no Eclipse dependency.
 */
public final class IdentityResolver {
    private final TooltipCache cache;

    public IdentityResolver(TooltipCache cache) {
        this.cache = cache;
    }

    /**
     * @return the identity, or null when neither tooltip is an Integration Server asset tooltip
     */
    public EditTracker.Identity resolve(TypeMappingTable table, String editorId, String partClass,
            String inputClass, String tooltip, String inputTooltip) {
        Optional<EntityRef> ref = cache.parse(tooltip);
        if (ref.isEmpty() && inputTooltip != null && !inputTooltip.equals(tooltip)) {
            ref = cache.parse(inputTooltip);
        }
        if (ref.isEmpty()) {
            return null;
        }
        EntityType type = table == null ? EntityType.UNKNOWN : table.resolve(editorId, partClass, inputClass);
        return new EditTracker.Identity(ref.get(), type);
    }
}
