import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * Generates the WorkAudit icons: a document page (folded corner) with three green check marks, grey text lines and a
 * blue magnifying glass at the lower right. Plain Java 17, no dependencies, no anti-aliasing: every pixel is decided by a
 * hard geometric test, so the result is crisp and byte-for-byte reproducible.
 *
 * Usage (from the repository root):
 *   java -Djava.awt.headless=true tools/GenerateIcons.java [output-dir]      default output-dir: WorkAudit/icons
 * Writes workaudit.png (16), workaudit@1.5x.png (24), workaudit@2x.png (32) and workaudit-large.png (64, README/feature).
 * Eclipse 4.25 picks the @1.5x file at 150 % and the @2x file at 200 % monitor zoom (same base name next to the 16 px file).
 *
 * Every size has its own parameter set ("designed per size, not downscaled"): the 16 px glyph is drawn pixel by pixel with
 * simplified shapes (one pixel strokes, 3 px diagonal check marks), the larger ones use thicker strokes and add details
 * (a highlight in the lens, a shaded fold).
 */
public final class GenerateIcons {
    static final int SLATE = 0xFF55657A;
    static final int PAGE = 0xFFF8FAFC;
    static final int FOLD = 0xFFD5DCE5;
    static final int GREEN = 0xFF2E9E44;
    static final int LINE = 0xFFAAB4C0;
    static final int LENS_RING = 0xFF2563B8;
    static final int HANDLE = 0xFF1E4F94;
    static final int LENS_FILL = 0xFFD6E8FB;
    static final int WHITE = 0xFFFFFFFF;

    /** Per-size design. Lengths in pixels; segments and circle use continuous coordinates (pixel centres at +0.5). */
    record Design(int size, int pageW, int pageH, int stroke, int fold, int tickX, int tickW, int tickH,
            double tickThick, int[] tickY, int lineX0, int lineX1, int lineThick, double lensCx, double lensCy,
            double lensR, double lensRing, double handleLen, double handleThick, boolean highlight, int halo) {
    }

    static Design design(int size) {
        switch (size) {
        case 16:
            return new Design(16, 12, 15, 1, 3, 2, 4, 3, 0, new int[] { 2, 5, 8 }, 7, 9, 1, 11.0, 11.0, 3.1, 1.15, 2.4,
                    1.8, false, 1);
        case 24:
            return new Design(24, 17, 22, 1, 5, 3, 5, 4, 1.8, new int[] { 2, 7, 12 }, 11, 13, 2, 17.4, 17.6, 4.4, 1.8,
                    3.0, 2.0, true, 1);
        case 32:
            return new Design(32, 24, 29, 2, 6, 4, 7, 6, 2.4, new int[] { 3, 9, 15 }, 14, 19, 2, 23.4, 24.2, 6.0, 2.2,
                    4.0, 3.0, true, 2);
        case 64:
            return new Design(64, 46, 58, 3, 12, 8, 16, 11, 4.8, new int[] { 6, 19, 32 }, 28, 38, 4, 46.8, 48.4, 12.0,
                    4.4, 8.0, 6.4, true, 3);
        default:
            throw new IllegalArgumentException("size " + size);
        }
    }

    static final class Canvas {
        final int n;
        final int[] px;

        Canvas(int n) {
            this.n = n;
            this.px = new int[n * n];
        }

        void set(int x, int y, int argb) {
            if (x >= 0 && y >= 0 && x < n && y < n) {
                px[y * n + x] = argb;
            }
        }

        int get(int x, int y) {
            return px[y * n + x];
        }

        void rect(int x0, int y0, int w, int h, int argb) {
            for (int y = y0; y < y0 + h; y++) {
                for (int x = x0; x < x0 + w; x++) {
                    set(x, y, argb);
                }
            }
        }

        BufferedImage image() {
            BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    img.setRGB(x, y, px[y * n + x]);
                }
            }
            return img;
        }
    }

    static double distToSegment(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / len2));
        double cx = ax + t * dx;
        double cy = ay + t * dy;
        return Math.hypot(px - cx, py - cy);
    }

    static void segment(Canvas c, double ax, double ay, double bx, double by, double thick, int argb) {
        for (int y = 0; y < c.n; y++) {
            for (int x = 0; x < c.n; x++) {
                if (distToSegment(x + 0.5, y + 0.5, ax, ay, bx, by) <= thick / 2) {
                    c.set(x, y, argb);
                }
            }
        }
    }

    /** Hand-placed 6x6 lens (ring, light fill, highlight) and a 4 px handle for the 16 px glyph. */
    static void drawLens16(Canvas c) {
        String[] rows = { ".RRRR.", "RFFFFR", "RFFFFR", "RFFFFR", "RFFFFR", ".RRRR." };
        for (int y = 0; y < 6; y++) {
            for (int x = 0; x < 6; x++) {
                char ch = rows[y].charAt(x);
                if (ch != '.') {
                    c.set(7 + x, 7 + y, ch == 'R' ? LENS_RING : LENS_FILL);
                }
            }
        }
        c.set(8, 8, WHITE);
        for (int i = 0; i < 4; i++) {
            c.set(12 + i, 12 + i, HANDLE);
        }
        c.set(13, 12, HANDLE);
        c.set(12, 13, HANDLE);
    }

    static Canvas draw(int size) {
        Design d = design(size);
        Canvas c = new Canvas(size);
        // page: outline, fill, folded corner (top right)
        c.rect(0, 0, d.pageW, d.pageH, SLATE);
        c.rect(d.stroke, d.stroke, d.pageW - 2 * d.stroke, d.pageH - 2 * d.stroke, PAGE);
        // folded corner: u,v are coordinates inside the fold square; above the diagonal is cut away
        int fx = d.pageW - 1 - d.fold;
        for (int v = 0; v <= d.fold; v++) {
            for (int u = 0; u <= d.fold; u++) {
                int x = fx + u;
                if (u > v) {
                    c.set(x, v, 0);
                } else {
                    boolean edge = u == v || v == d.fold || u == 0 || (d.stroke >= 2 && (u == v - 1 || v == d.fold - 1));
                    c.set(x, v, edge ? SLATE : FOLD);
                }
            }
        }
        // grey text lines
        for (int ty : d.tickY) {
            int ly = ty + (d.tickH - d.lineThick) / 2 + (d.size == 16 ? 0 : 0);
            c.rect(d.lineX0, ly, d.lineX1 - d.lineX0 + 1, d.lineThick, LINE);
        }
        // green check marks
        for (int ty : d.tickY) {
            if (d.size == 16) { // pixel-art tick
                c.set(d.tickX, ty + 1, GREEN);
                c.set(d.tickX + 1, ty + 2, GREEN);
                c.set(d.tickX + 2, ty + 1, GREEN);
                c.set(d.tickX + 3, ty, GREEN);
            } else {
                double mx = d.tickX + d.tickW * 0.38;
                segment(c, d.tickX + d.tickThick / 2, ty + d.tickH * 0.55, mx, ty + d.tickH - d.tickThick / 2 + 0.3,
                        d.tickThick, GREEN);
                segment(c, mx, ty + d.tickH - d.tickThick / 2 + 0.3, d.tickX + d.tickW - d.tickThick / 2,
                        ty + d.tickThick / 2, d.tickThick, GREEN);
            }
        }
        if (size == 16) {
            drawLens16(c);
            return c;
        }
        // magnifier: handle first, then lens with a halo that separates it from the page
        double hx0 = d.lensCx + (d.lensR - 0.2) * Math.cos(Math.PI / 4);
        double hy0 = d.lensCy + (d.lensR - 0.2) * Math.sin(Math.PI / 4);
        double hx1 = hx0 + d.handleLen * Math.cos(Math.PI / 4);
        double hy1 = hy0 + d.handleLen * Math.sin(Math.PI / 4);
        // halo only over existing page pixels (never adds a white blob on the transparent background)
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int cur = c.get(x, y);
                if (cur == PAGE || cur == LINE || cur == GREEN) {
                    double px = x + 0.5;
                    double py = y + 0.5;
                    boolean inHalo = Math.hypot(px - d.lensCx, py - d.lensCy) <= d.lensR + d.halo
                            || distToSegment(px, py, hx0, hy0, hx1, hy1) <= d.handleThick / 2 + d.halo;
                    if (inHalo) {
                        c.set(x, y, PAGE);
                    }
                }
            }
        }
        segment(c, hx0, hy0, hx1, hy1, d.handleThick, HANDLE);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double r = Math.hypot(x + 0.5 - d.lensCx, y + 0.5 - d.lensCy);
                if (r <= d.lensR) {
                    c.set(x, y, r > d.lensR - d.lensRing ? LENS_RING : LENS_FILL);
                }
            }
        }
        if (d.highlight) {
            int hs = Math.max(1, size / 16);
            int hx = (int) Math.round(d.lensCx - d.lensR * 0.45) - hs / 2;
            int hy = (int) Math.round(d.lensCy - d.lensR * 0.45) - hs / 2;
            c.rect(hx, hy, hs, hs, WHITE);
        } else {
            c.set(8, 8, WHITE);
        }
        return c;
    }

    public static void main(String[] args) throws IOException {
        System.setProperty("java.awt.headless", "true");
        File dir = new File(args.length > 0 ? args[0] : "WorkAudit/icons");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("cannot create " + dir);
        }
        write(draw(16), new File(dir, "workaudit.png"));
        write(draw(24), new File(dir, "workaudit@1.5x.png"));
        write(draw(32), new File(dir, "workaudit@2x.png"));
        write(draw(64), new File(dir, "workaudit-large.png"));
        System.out.println("icons written to " + dir.getAbsolutePath());
    }

    static void write(Canvas c, File f) throws IOException {
        if (!ImageIO.write(c.image(), "png", f)) {
            throw new IOException("no PNG writer");
        }
    }
}
