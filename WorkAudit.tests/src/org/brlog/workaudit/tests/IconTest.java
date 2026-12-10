package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.net.URL;

import javax.imageio.ImageIO;

import org.brlog.workaudit.Activator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

/** The icon files that plugin.xml references decode as PNG with alpha, in the exact sizes Eclipse expects. */
class IconTest {
    private static BufferedImage load(String path) throws Exception {
        Bundle b = FrameworkUtil.getBundle(Activator.class);
        assertNotNull(b, "tests must run inside the OSGi runtime");
        URL u = b.getEntry(path);
        assertNotNull(u, "missing icon " + path);
        try (InputStream in = u.openStream()) {
            BufferedImage img = ImageIO.read(in);
            assertNotNull(img, "not a decodable image: " + path);
            return img;
        }
    }

    @ParameterizedTest
    @CsvSource({ "icons/workaudit.png,16", "icons/workaudit@1.5x.png,24", "icons/workaudit@2x.png,32",
            "icons/workaudit-large.png,64" })
    void hasExactSizeAndAlpha(String path, int size) throws Exception {
        BufferedImage img = load(path);
        assertEquals(size, img.getWidth(), path);
        assertEquals(size, img.getHeight(), path);
        assertTrue(img.getColorModel().hasAlpha(), path + " must have an alpha channel");
    }

    @ParameterizedTest
    @CsvSource({ "icons/workaudit.png,16", "icons/workaudit@1.5x.png,24", "icons/workaudit@2x.png,32",
            "icons/workaudit-large.png,64" })
    void backgroundIsTransparentAndGlyphIsOpaqueAndCrisp(String path, int size) throws Exception {
        BufferedImage img = load(path);
        int n = size - 1;
        for (int[] corner : new int[][] { { 0, n }, { n, 0 } }) { // bottom-left and top-right (page is cut / empty there)
            assertEquals(0, img.getRGB(corner[0], corner[1]) >>> 24, "corner must be transparent in " + path);
        }
        int opaque = 0;
        int transparent = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int a = img.getRGB(x, y) >>> 24;
                assertTrue(a == 0 || a == 255, "no anti-aliased pixels expected in " + path + " at " + x + "," + y);
                if (a == 255) {
                    opaque++;
                } else {
                    transparent++;
                }
            }
        }
        assertTrue(opaque > size * size / 3, "glyph too small in " + path);
        assertTrue(transparent > 0, "no transparency in " + path);
    }

    @Test
    void glyphUsesGreenTicksAndBlueMagnifier() throws Exception {
        BufferedImage img = load("icons/workaudit.png");
        boolean green = false;
        boolean blue = false;
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int p = img.getRGB(x, y);
                int r = (p >> 16) & 255;
                int g = (p >> 8) & 255;
                int b = p & 255;
                if ((p >>> 24) == 255 && g > r + 40 && g > b + 40) {
                    green = true;
                }
                if ((p >>> 24) == 255 && b > r + 60 && b > g + 20) {
                    blue = true;
                }
            }
        }
        assertTrue(green, "green check marks");
        assertTrue(blue, "blue magnifier");
    }
}
