package dev.targethud;

import net.minecraft.client.gui.GuiGraphics;

/**
 * Мелкие помощники для рисования в GUI.
 * В ванильном GuiGraphics нет скруглённых прямоугольников, поэтому они собираются из горизонтальных
 * полос, у которых края сдвинуты по дуге окружности. Все размеры здесь — целые "под-единицы"
 * (HUD рисуется в удвоенном разрешении, см. TargetHud), поэтому углы получаются гладкими.
 */
final class Draw {
    private Draw() {}

    // ---------- цвета ----------

    static int clamp255(int v) {
        return Math.max(0, Math.min(255, v));
    }

    /** Цвет 0xRRGGBB + альфа 0..255 -> ARGB. */
    static int alpha(int rgb, int a) {
        return (clamp255(a) << 24) | (rgb & 0xFFFFFF);
    }

    static int rgb(int r, int g, int b) {
        return (clamp255(r) << 16) | (clamp255(g) << 8) | clamp255(b);
    }

    static int r(int c) { return (c >> 16) & 0xFF; }
    static int g(int c) { return (c >> 8) & 0xFF; }
    static int b(int c) { return c & 0xFF; }

    /** Осветление как в оригинале: канал + (255 - канал) / 4. */
    static int lighten(int rgb) {
        return rgb(r(rgb) + (255 - r(rgb)) / 4, g(rgb) + (255 - g(rgb)) / 4, b(rgb) + (255 - b(rgb)) / 4);
    }

    /** Умножение каналов на k. */
    static int mul(int rgb, float k) {
        return rgb((int) (r(rgb) * k), (int) (g(rgb) * k), (int) (b(rgb) * k));
    }

    /** Линейная интерполяция двух ARGB-цветов (по всем четырём каналам). */
    static int lerp(int c1, int c2, float t) {
        int a = (int) (((c1 >>> 24) & 0xFF) + (((c2 >>> 24) & 0xFF) - ((c1 >>> 24) & 0xFF)) * t);
        int rr = (int) (r(c1) + (r(c2) - r(c1)) * t);
        int gg = (int) (g(c1) + (g(c2) - g(c1)) * t);
        int bb = (int) (b(c1) + (b(c2) - b(c1)) * t);
        return (clamp255(a) << 24) | (clamp255(rr) << 16) | (clamp255(gg) << 8) | clamp255(bb);
    }

    // ---------- фигуры ----------

    /** Насколько сдвинут край i-й строки (счёт от ближайшего края) у скруглённого прямоугольника. */
    private static int inset(int i, int size, int radius) {
        double d = Math.min(i + 0.5, size - i - 0.5);
        if (d >= radius) return 0;
        double dy = radius - d;
        double reach = Math.sqrt(Math.max(0.0, radius * (double) radius - dy * dy));
        return (int) Math.round(radius - reach);
    }

    /** Залитый скруглённый прямоугольник. */
    static void roundRect(GuiGraphics g, int x, int y, int w, int h, int radius, int argb) {
        if (w <= 0 || h <= 0 || (argb >>> 24) == 0) return;
        int r = Math.min(radius, Math.min(w, h) / 2);
        if (r <= 0) {
            g.fill(x, y, x + w, y + h, argb);
            return;
        }
        // соседние строки с одинаковым сдвигом сливаем в один fill
        int runStart = 0;
        int runInset = inset(0, h, r);
        for (int i = 1; i <= h; i++) {
            int ins = i < h ? inset(i, h, r) : -1;
            if (ins != runInset) {
                g.fill(x + runInset, y + runStart, x + w - runInset, y + i, argb);
                runStart = i;
                runInset = ins;
            }
        }
    }

    /** Скруглённый прямоугольник с горизонтальным градиентом слева (c1) направо (c2). */
    static void roundRectGradientH(GuiGraphics g, int x, int y, int w, int h, int radius, int c1, int c2) {
        if (w <= 0 || h <= 0) return;
        int r = Math.min(radius, Math.min(w, h) / 2);
        for (int j = 0; j < w; j++) {
            int ins = r > 0 ? inset(j, w, r) : 0;
            if (ins * 2 >= h) continue;
            g.fill(x + j, y + ins, x + j + 1, y + h - ins, lerp(c1, c2, (j + 0.5f) / w));
        }
    }

    /**
     * Закрашивает четыре "внешних" угла прямоугольника цветом argb — так квадратная текстура (голова)
     * визуально получает скруглённые углы поверх однотонной подложки.
     */
    static void cutCorners(GuiGraphics g, int x, int y, int w, int h, int radius, int argb) {
        int r = Math.min(radius, Math.min(w, h) / 2);
        for (int i = 0; i < r; i++) {
            int ins = inset(i, h, r);
            if (ins <= 0) continue;
            g.fill(x, y + i, x + ins, y + i + 1, argb);
            g.fill(x + w - ins, y + i, x + w, y + i + 1, argb);
            g.fill(x, y + h - 1 - i, x + ins, y + h - i, argb);
            g.fill(x + w - ins, y + h - 1 - i, x + w, y + h - i, argb);
        }
    }
}
