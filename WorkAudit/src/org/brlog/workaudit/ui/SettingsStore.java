package org.brlog.workaudit.ui;

import java.util.concurrent.CopyOnWriteArrayList;

import org.brlog.workaudit.Activator;
import org.brlog.workaudit.settings.DetectionMode;
import org.brlog.workaudit.settings.Settings;
import org.brlog.workaudit.settings.SettingsCodec;
import org.brlog.workaudit.sort.SortOrder;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.osgi.service.prefs.BackingStoreException;

/**
 * Preference access. {@link #get()} returns an immutable, always valid snapshot (a volatile read: safe on the hot
 * path); the preference node is read once ({@link #ensureLoaded()}, called from the writer job or the preference
 * page, not from the UI thread at startup) and re-read whenever it changes. Writes never throw.
 */
public final class SettingsStore {
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile Settings current = SettingsCodec.defaults();
    private static boolean loaded;
    private static IEclipsePreferences node;

    private SettingsStore() {
    }

    public static Settings get() {
        return current;
    }

    /** Reads the preference node (file I/O the first time). Idempotent. */
    public static synchronized void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            node = InstanceScope.INSTANCE.getNode(Activator.PLUGIN_ID);
            node.addPreferenceChangeListener(ev -> reload(true));
            reload(false);
        } catch (RuntimeException e) {
            Activator.log("Preferences not readable, using defaults", e); //$NON-NLS-1$
        }
    }

    private static void reload(boolean notify) {
        IEclipsePreferences n = node;
        if (n == null) {
            return;
        }
        try {
            current = SettingsCodec.fromStored(k -> n.get(k, null));
        } catch (RuntimeException e) {
            Activator.log("Preferences not readable, using defaults", e); //$NON-NLS-1$
            current = SettingsCodec.defaults();
        }
        if (notify) {
            for (Runnable r : LISTENERS) {
                try {
                    r.run();
                } catch (RuntimeException e) {
                    // a failing listener must not stop the others
                }
            }
        }
    }

    public static void addListener(Runnable r) {
        LISTENERS.addIfAbsent(r);
    }

    public static void removeListener(Runnable r) {
        LISTENERS.remove(r);
    }

    /** Stores the values of the preference page. {@code typeMappingText} null removes the key (defaults). */
    public static void save(int retentionDays, DetectionMode mode, boolean bom, String typeMappingText) {
        ensureLoaded();
        IEclipsePreferences n = node;
        if (n == null) {
            return;
        }
        n.putInt(SettingsCodec.KEY_RETENTION, retentionDays);
        n.put(SettingsCodec.KEY_MODE, mode.name());
        n.putBoolean(SettingsCodec.KEY_BOM, bom);
        if (typeMappingText == null) {
            n.remove(SettingsCodec.KEY_TYPES);
        } else {
            n.put(SettingsCodec.KEY_TYPES, typeMappingText);
        }
        flushLater();
    }

    public static void saveSortOrder(SortOrder order) {
        ensureLoaded();
        IEclipsePreferences n = node;
        if (n != null) {
            n.put(SettingsCodec.KEY_SORT, order.name());
            flushLater();
        }
    }

    private static void flushLater() {
        Job j = new Job("WorkAudit: save preferences") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    IEclipsePreferences n = node;
                    if (n != null) {
                        n.flush();
                    }
                } catch (BackingStoreException | RuntimeException e) {
                    Activator.log("Preferences not saved", e); //$NON-NLS-1$
                }
                return Status.OK_STATUS;
            }
        };
        j.setSystem(true);
        j.setPriority(Job.DECORATE);
        j.schedule(500);
    }
}
