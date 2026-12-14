package org.brlog.workaudit.ui;

import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.brlog.workaudit.Activator;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.Node;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.resource.ImageRegistry;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.ui.ISharedImages;
import org.eclipse.ui.PlatformUI;
import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.Platform;

/**
 * Icons of the tree: bundled server and package icons, and for entities the icon the Designer shows on the editor tab
 * of that type (copied from the editor title image the first time an editor of the type is seen, and kept as a PNG in
 * the state directory so that days viewed after a restart still show it). All methods must be called on the UI thread.
 */
final class TreeIcons {
    private static ImageRegistry registry;

    private TreeIcons() {
    }

    private static ImageRegistry registry() {
        if (registry == null) {
            registry = new ImageRegistry();
        }
        return registry;
    }

    private static Image bundled(String key, String path) {
        ImageRegistry r = registry();
        Image i = r.get(key);
        if (i == null) {
            try {
                URL url = FileLocator.find(Platform.getBundle(Activator.PLUGIN_ID), new org.eclipse.core.runtime.Path(path), null);
                if (url != null) {
                    r.put(key, ImageDescriptor.createFromURL(url));
                    i = r.get(key);
                }
            } catch (RuntimeException e) {
                // fall through to the shared image
            }
        }
        return i;
    }

    static Image of(Node n) {
        ISharedImages si = PlatformUI.getWorkbench().getSharedImages();
        Image i = null;
        switch (n.kind()) {
        case SERVER:
            i = bundled("server", "icons/server.png"); //$NON-NLS-1$ //$NON-NLS-2$
            return i != null ? i : si.getImage(ISharedImages.IMG_OBJ_FOLDER);
        case PACKAGE:
            i = bundled("package", "icons/package.png"); //$NON-NLS-1$ //$NON-NLS-2$
            return i != null ? i : si.getImage(ISharedImages.IMG_OBJ_FOLDER);
        default:
            i = forType(n.type());
            return i != null ? i : si.getImage(ISharedImages.IMG_OBJ_FILE);
        }
    }

    private static String key(EntityType t) {
        return "type:" + t.label(); //$NON-NLS-1$
    }

    private static Path file(EntityType t) {
        Path dir = Activator.stateDirectory();
        if (dir == null) {
            return null;
        }
        String safe = t.label().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_"); //$NON-NLS-1$ //$NON-NLS-2$
        return dir.resolve("icons").resolve(safe + ".png"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** Icon of the type: remembered copy, else the persisted PNG, else null. */
    static Image forType(EntityType t) {
        if (t == null || t.isUnknown()) {
            return null;
        }
        ImageRegistry r = registry();
        Image i = r.get(key(t));
        if (i != null) {
            return i;
        }
        try {
            Path f = file(t);
            if (f != null && Files.isRegularFile(f)) {
                ImageData[] d = new ImageLoader().load(f.toString());
                if (d.length > 0) {
                    r.put(key(t), ImageDescriptor.createFromImageData(d[0]));
                    return r.get(key(t));
                }
            }
        } catch (RuntimeException e) {
            // unreadable file: the placeholder is shown
        }
        return null;
    }

    /** Remembers (and persists) the editor icon of the type; the first one wins. Never throws. */
    static void remember(EntityType t, Image img) {
        try {
            if (t == null || t.isUnknown() || img == null || img.isDisposed()) {
                return;
            }
            ImageRegistry r = registry();
            if (r.getDescriptor(key(t)) != null) {
                return;
            }
            ImageData data = img.getImageData();
            r.put(key(t), ImageDescriptor.createFromImageData(data));
            Path f = file(t);
            if (f != null) {
                Files.createDirectories(f.getParent());
                ImageLoader l = new ImageLoader();
                l.data = new ImageData[] { data };
                l.save(f.toString(), SWT.IMAGE_PNG);
            }
        } catch (Exception | LinkageError e) {
            // optional: the placeholder is shown
        }
    }
}
