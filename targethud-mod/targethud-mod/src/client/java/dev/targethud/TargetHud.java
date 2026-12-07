package dev.targethud;

import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * TargetHud в стиле оригинального TargetInfoWidget: тёмная подложка со свечением и каймой,
 * голова со вспышкой при ударе, ник, "Health: N,N", полоска HP с золотым слоем поглощения
 * и радиальные частицы при каждом попадании.
 *
 * Цель — последняя сущность, по которой вы ударили (показывается {@link #TARGET_TIMEOUT_MS} мс
 * после последнего удара). При открытом чате показывается ваш собственный HUD, чтобы его можно было
 * увидеть без боя.
 *
 * Всё рисуется в "под-единицах": HUD масштабируется на 0.5, а координаты удваиваются.
 * Благодаря этому скругления и размеры вроде 4.5 / 0.8 получаются точнее, чем на целых пикселях GUI.
 */
public final class TargetHud {
    public static final TargetHud INSTANCE = new TargetHud();

    // ---------------- настройки ----------------
    /** Позиция левого верхнего угла в GUI-координатах (как у оригинала: 30, 30). */
    private static final float POS_X = 30f;
    private static final float POS_Y = 30f;
    /** Общий масштаб HUD. 1.0 = размеры оригинала в единицах GUI. */
    private static final float SCALE = 1.0f;
    /** Сколько миллисекунд показывать цель после последнего удара. */
    private static final long TARGET_TIMEOUT_MS = 4000L;

    // ---------------- цвета (сняты с эталонной картинки) ----------------
    private static final int PRIMARY = 0xACAFFF; // цвет темы: "Health:", полоска HP, частицы, свечение
    private static final int GOLD = 0xFFD700;    // полоска поглощения
    private static final int BG = 0x181C1A;      // тёмная подложка

    // ---------------- состояние ----------------
    private LivingEntity attacked;
    private long attackedAt;

    private LivingEntity shown;
    private float show;                // 0..1, плавное появление/скрытие
    private float healthAnim;
    private float absorptionAnim;
    private float lastHealth = -1f;
    private float hitFlash;
    private long flashHoldUntil;

    private long lastNs;
    private float stepAcc;
    private final List<Particle> particles = new ArrayList<>();
    private final Random random = new Random();

    private TargetHud() {}

    /** Вызывается при ударе по сущности. */
    public void onAttack(LivingEntity entity) {
        this.attacked = entity;
        this.attackedAt = System.currentTimeMillis();
    }

    // ---------------- логика цели ----------------

    private LivingEntity pickTarget(Minecraft mc, long nowMs) {
        if (attacked != null && (attacked.isRemoved() || nowMs - attackedAt > TARGET_TIMEOUT_MS)) {
            attacked = null;
        }
        if (attacked != null) return attacked;
        if (mc.screen instanceof ChatScreen) return mc.player;
        return null;
    }

    // ---------------- рендер ----------------

    public void render(GuiGraphics g, DeltaTracker tracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        long nowNs = System.nanoTime();
        float dt = lastNs == 0L ? 0f : Math.min((nowNs - lastNs) / 1_000_000_000f, 0.1f);
        lastNs = nowNs;
        long nowMs = System.currentTimeMillis();

        LivingEntity wanted = pickTarget(mc, nowMs);
        if (wanted != null && wanted != shown) {
            shown = wanted;
            lastHealth = -1f;
            float max = Math.max(1f, wanted.getMaxHealth());
            healthAnim = clamp01(wanted.getHealth() / max);
            absorptionAnim = clamp01(wanted.getAbsorptionAmount() / max);
            hitFlash = 0f;
        }

        // плавное появление / исчезновение (быстрый старт, долгий хвост — как EXPO_OUT)
        show += ((wanted != null ? 1f : 0f) - show) * (1f - (float) Math.exp(-7.5 * dt));
        if (wanted == null && show <= 0.01f) {
            shown = null;
            show = 0f;
            particles.clear();
            return;
        }
        if (shown == null || show <= 0.01f) return;

        float anim = show;
        int fa = (int) (anim * 255f);

        float hp = shown.getHealth();
        float maxHp = Math.max(1f, shown.getMaxHealth());
        float absorb = shown.getAbsorptionAmount();

        boolean gotHit = lastHealth > 0f && hp < lastHealth;
        lastHealth = hp;
        if (gotHit) flashHoldUntil = nowMs + 900L;
        boolean holding = nowMs < flashHoldUntil;

        hitFlash = approach(hitFlash, holding ? 1f : 0f, holding ? 0.25f : 0.025f, dt);
        healthAnim = clamp01(approach(healthAnim, hp / maxHp, 0.1f, dt));
        float absorptionPercent = absorb > 0f ? Math.min(absorb / maxHp, 1f) : 0f;
        absorptionAnim = clamp01(approach(absorptionAnim, absorptionPercent, 0.08f, dt));

        // геометрия в под-единицах (1 единица GUI оригинала = 2)
        final int headSize = s(26f);
        final int pad = s(3f);
        final int headX = pad;
        final int headY = (headSize + pad * 2 - headSize) / 2;

        if (gotHit) spawnParticles(headX, headY, headSize);
        stepParticles(dt);

        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(POS_X, POS_Y - (1f - anim) * 4f * SCALE);
        pose.scale(SCALE * 0.5f, SCALE * 0.5f);
        try {
            draw(g, mc.font, anim, fa, hp, absorb);
        } finally {
            pose.popMatrix();
        }
    }

    private void draw(GuiGraphics g, Font font, float anim, int fa, float hp, float absorb) {
        final int headSize = s(26f);
        final int pad = s(3f);
        final int gap = s(3f);
        final int barH = s(4.5f);
        final int barRound = s(0.8f);
        final int round = s(7f);
        final int width = s(94f);
        final int height = headSize + pad * 2;
        final int headR = s(6f);

        final int headX = pad;
        final int headY = (height - headSize) / 2;

        // ---- фон: свечение -> кайма -> тёмная подложка ----
        Draw.roundRect(g, -s(2f), -s(2f), width + s(4f), height + s(4f), round + s(2f),
                Draw.alpha(PRIMARY, (int) (anim * 15)));
        Draw.roundRect(g, -1, -1, width + 2, height + 2, round + 1,
                Draw.alpha(PRIMARY, (int) (anim * 40)));
        Draw.roundRect(g, 0, 0, width, height, round, Draw.alpha(BG, fa));

        // ---- голова ----
        if (shown instanceof AbstractClientPlayer player) {
            PlayerFaceRenderer.draw(g, player.getSkin(), headX, headY, headSize);
            if (fa < 255) {
                // при появлении голова "проявляется" из подложки
                Draw.roundRect(g, headX, headY, headSize, headSize, headR, Draw.alpha(BG, 255 - fa));
            }
            // скругляем углы квадратной текстуры цветом подложки
            Draw.cutCorners(g, headX, headY, headSize, headSize, headR, Draw.alpha(BG, fa));
        } else {
            Draw.roundRect(g, headX, headY, headSize, headSize, headR, Draw.alpha(0x1E1E1E, (int) (200 * anim)));
            float qSize = 18f;
            float qW = textWidth(font, "?", qSize);
            float qH = qSize * 2f * 7f / 8f; // высота заглавной буквы ванильного шрифта
            drawText(g, font, "?", headX + (headSize - qW) / 2f, headY + (headSize - qH) / 2f, qSize,
                    Draw.alpha(0xFFFFFF, fa));
        }

        if (hitFlash > 0.004f) {
            Draw.roundRect(g, headX, headY, headSize, headSize, headR,
                    Draw.alpha(0xFF0000, (int) (hitFlash * 127f * anim)));
        }

        // ---- текст: ник и Health ----
        final float textX = headX + headSize + gap;
        String name = shown.getName().getString();
        float nameSize = 6.5f;
        float availW = width - textX - pad;
        float nameW = textWidth(font, name, nameSize);
        if (nameW > availW) nameSize *= availW / nameW; // длинный ник ужимаем, чтобы влез в рамку
        float nameY = pad + s(2f);
        drawText(g, font, name, textX, nameY, nameSize, Draw.alpha(0xFFFFFF, fa));

        float healthY = nameY + s(6.5f) + s(2.5f);
        float labelSize = 5.5f;
        float numSize = 6f;
        String label = "Health:";
        float labelW = textWidth(font, label, labelSize);
        drawText(g, font, label, textX, healthY, labelSize, Draw.alpha(PRIMARY, fa));
        String hpNum = String.format(Locale.ROOT, "%.1f", hp).replace('.', ',');
        drawText(g, font, hpNum, textX + labelW + s(0.5f), healthY - s(0.3f), numSize, Draw.alpha(0xFFFFFF, fa));

        // ---- полоска HP ----
        final int barX = headX + headSize + s(4f);
        final int barY = height - pad - barH - s(1.5f);
        final int barW = width - (headX + headSize + s(4f)) - pad - s(3f);

        Draw.roundRect(g, barX, barY, barW, barH, barRound,
                Draw.alpha(Draw.mul(PRIMARY, 0.2f), (int) (180 * anim)));

        if (healthAnim > 0f) {
            int filled = Math.round(barW * healthAnim);
            if (filled > s(1f)) {
                gradientBar(g, barX, barY, filled, barH, barRound, PRIMARY, fa);
            }
        }
        if (absorb > 0f || absorptionAnim > 0.01f) {
            int goldW = Math.round(barW * absorptionAnim);
            if (goldW > 0) {
                gradientBar(g, barX, barY, goldW, barH, barRound, GOLD, fa);
            }
        }

        // ---- частицы ----
        for (Particle p : particles) {
            int size = Math.max(2, Math.round(p.size));
            int a = (int) (p.alpha() * fa);
            Draw.roundRect(g, Math.round(p.x - size / 2f), Math.round(p.y - size / 2f), size, size, size / 2,
                    Draw.alpha(PRIMARY, a));
        }
    }

    /** Полоска с градиентом слева направо: светлее на 1/4 -> темнее до 65% (как в оригинале). */
    private static void gradientBar(GuiGraphics g, int x, int y, int w, int h, int r, int base, int fa) {
        int c1 = Draw.alpha(Draw.lighten(base), fa);
        int c2 = Draw.alpha(Draw.mul(base, 0.65f), fa);
        Draw.roundRectGradientH(g, x, y, w, h, r, c1, c2);
    }

    // ---------------- текст ----------------

    private static Component bold(String s) {
        return Component.literal(s).withStyle(ChatFormatting.BOLD);
    }

    /** Ширина в под-единицах для размера шрифта size (в единицах оригинала; ванильный шрифт = 8). */
    private static float textWidth(Font font, String s, float size) {
        return font.width(bold(s)) * (size * 2f / 8f);
    }

    private static void drawText(GuiGraphics g, Font font, String s, float x, float y, float size, int argb) {
        if ((argb >>> 24) < 8) return; // почти прозрачный текст ваниль рисует непрозрачным — пропускаем
        float sc = size * 2f / 8f;
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(sc, sc);
        g.drawString(font, bold(s), 0, 0, argb, false);
        pose.popMatrix();
    }

    // ---------------- частицы ----------------

    private static final class Particle {
        float x, y, vx, vy, life, maxLife, size;

        Particle(float x, float y, float vx, float vy, float life, float size) {
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
            this.life = life;
            this.maxLife = life;
            this.size = size;
        }

        /** Один "кадр" физики при 60 FPS. Возвращает true, когда частица умерла. */
        boolean step() {
            x += vx;
            y += vy;
            vy += 0.04f;
            vx *= 0.97f;
            vy *= 0.97f;
            life -= 1f;
            return life <= 0f;
        }

        float alpha() {
            return Math.max(0f, life / maxLife);
        }
    }

    private void spawnParticles(int headX, int headY, int headSize) {
        final int count = 14;
        for (int i = 0; i < count; i++) {
            float angle = (float) (i * (Math.PI * 2 / count) + random.nextFloat() * 0.3f);
            float radius = headSize / 2f;
            float cx = headX + headSize / 2f + (float) (Math.cos(angle) * radius);
            float cy = headY + headSize / 2f + (float) (Math.sin(angle) * radius);
            float speed = (0.3f + random.nextFloat() * 0.5f) * 2f;
            float vx = (float) (Math.cos(angle) * speed);
            float vy = (float) (Math.sin(angle) * speed);
            float size = (2f + random.nextFloat() * 2f) * 2f;
            float life = 20f + random.nextFloat() * 15f;
            particles.add(new Particle(cx, cy, vx, vy, life, size));
        }
    }

    private void stepParticles(float dt) {
        stepAcc += dt * 60f;
        int steps = (int) stepAcc;
        stepAcc -= steps;
        for (int n = 0; n < steps; n++) {
            Iterator<Particle> it = particles.iterator();
            while (it.hasNext()) {
                if (it.next().step()) it.remove();
            }
        }
    }

    // ---------------- математика ----------------

    /** Единицы оригинала -> под-единицы (целые). */
    private static int s(float units) {
        return Math.round(units * 2f);
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    /** Плавное приближение к цели; коэффициент f60 задан "на кадр при 60 FPS", как в оригинале. */
    private static float approach(float cur, float target, float f60, float dt) {
        return cur + (target - cur) * (1f - (float) Math.pow(1f - f60, dt * 60f));
    }
}
