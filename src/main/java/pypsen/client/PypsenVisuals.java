package pypsen.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Pypsen Visuals 2.0 — a self-contained, purely client-side visual layer.
 *
 * <p>Everything here draws with {@link DrawContext} fills and text, so it works
 * on 1.20.1, 1.21.11 and 26.3 without extra mixins or render APIs. Damage
 * numbers and kill effects are derived from entity health changes, which makes
 * them work for every aura/trigger engine automatically.</p>
 */
public final class PypsenVisuals {

    // ── MASTER / MODULE TOGGLES ──
    public static boolean overlayOn = true, watermarkOn = true, modListOn = true;
    public static boolean radarOn = true, keystrokesOn = true, graphOn = true, toastsOn = true;
    public static boolean damageNumbersOn = true, killEffectsOn = true, trailsOn = true;
    public static boolean itemHudOn = true, targetRingOn = true, nameTagsOn = false;
    public static boolean auroraOn = false, vignetteOn = true, lowHpPulseOn = true;
    public static boolean hitSplashOn = true, comboOverlayOn = true;

    // ── SETTINGS ──
    public static int theme = 0;
    public static float radarRange = 48f;
    public static int keyOverlay = GLFW.GLFW_KEY_UNKNOWN;

    public static final String[] THEMES = {"Aurora", "Sunset", "Cyber", "Candy", "Mono", "Rainbow"};

    private static final String[] THEME_MODULES = {
            "Speed", "KillAura", "Hitbox", "Fly", "XRay", "Velocity", "AimAssist", "Visuals",
            "Strafe", "Noclip", "AntiFlag", "AutoClicker", "TriggerBot", "2D ESP", "AutoTotem",
            "AimLock", "Spider", "NoWeb", "Freeze", "AirJump", "NoFall", "Jesus", "FullBright",
            "NameHider", "Ambient", "Spins", "BaseFinder", "AI Aura", "Crystal Aura", "FakeLag",
            "AutoEat", "Spider Pro", "Noclip Pro", "Stealth"
    };

    // ── RUNTIME STATE ──
    private static final class DamageNumber {
        final double x, y, z;
        final float value;
        final long start;
        final boolean crit;

        DamageNumber(double x, double y, double z, float value, boolean crit) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.value = value;
            this.crit = crit;
            this.start = System.currentTimeMillis();
        }
    }

    private static final class KillFx {
        final double x, y, z;
        final String name;
        final long start;

        KillFx(double x, double y, double z, String name) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.name = name;
            this.start = System.currentTimeMillis();
        }
    }

    private static final class Splash {
        final double x, y, z;
        final long start;

        Splash(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.start = System.currentTimeMillis();
        }
    }

    private static final class Toast {
        final String text;
        final int rgb;
        final long start;

        Toast(String text, int rgb) {
            this.text = text;
            this.rgb = rgb;
            this.start = System.currentTimeMillis();
        }
    }

    private static final class TrailPoint {
        final double x, y, z;
        final long time;

        TrailPoint(double x, double y, double z, long time) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.time = time;
        }
    }

    private static final class View {
        Vec3d cam;
        org.joml.Vector3f right;
        org.joml.Vector3f up;
        org.joml.Vector3f forward;
        double focal;
        int sw, sh;
    }

    private static final List<DamageNumber> damageNumbers = new ArrayList<>();
    private static final List<KillFx> killEffects = new ArrayList<>();
    private static final List<Splash> splashes = new ArrayList<>();
    private static final List<Toast> toasts = new ArrayList<>();
    private static final List<TrailPoint> trail = new ArrayList<>();
    private static final Map<Integer, Float> lastHealth = new HashMap<>();
    private static final java.util.Set<Integer> killedIds = new java.util.HashSet<>();
    private static final Random random = new Random();

    private static final boolean[] lastModuleState = new boolean[THEME_MODULES.length];
    private static final long[] moduleOnAt = new long[THEME_MODULES.length];
    private static final boolean[] moduleState = new boolean[THEME_MODULES.length];
    private static boolean moduleStateReady = false;

    private static final float[] tpsHistory = new float[64];
    private static final float[] pingHistory = new float[64];
    private static int historyIndex = 0;
    private static long lastHistorySample = 0L;
    private static long lastTrailSample = 0L;
    private static boolean leftDown = false, rightDown = false;
    private static final List<Long> leftClicks = new ArrayList<>();
    private static final List<Long> rightClicks = new ArrayList<>();
    private static final java.util.Set<Integer> pressedKeys = new java.util.HashSet<>();

    private PypsenVisuals() {}

    // ══════════════════════════════════════════════════════════════════
    // TICK / EVENTS
    // ══════════════════════════════════════════════════════════════════

    /** Called once per client tick from the main initializer. */
    public static void tick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) {
            lastHealth.clear();
            trail.clear();
            return;
        }
        long now = System.currentTimeMillis();

        sampleHistory(mc);
        trackModules(now);
        trackClicks(mc, now);
        scanHealth(mc, now);
        updateTrail(mc, now);
        spawnTrailParticles(mc);

        prune(now);
    }

    /** Optional keybind to toggle the whole visual overlay. */
    public static void handleKey(long handle) {
        if (keyOverlay == GLFW.GLFW_KEY_UNKNOWN) return;
        boolean down = GLFW.glfwGetKey(handle, keyOverlay) == GLFW.GLFW_PRESS;
        if (down && pressedKeys.add(keyOverlay)) {
            overlayOn = !overlayOn;
            pushToast(overlayOn ? "Overlay ON" : "Overlay OFF", themeColor(0f, 1f));
        }
        if (!down) pressedKeys.remove(keyOverlay);
    }

    public static void panic() {
        damageNumbers.clear();
        killEffects.clear();
        splashes.clear();
        toasts.clear();
        trail.clear();
        moduleStateReady = false;
    }

    private static void sampleHistory(MinecraftClient mc) {
        long now = System.currentTimeMillis();
        if (now - lastHistorySample < 1000L) return;
        lastHistorySample = now;
        tpsHistory[historyIndex] = MathHelper.clamp(PypsenClient.getCurrentTps(), 0f, 20f);
        pingHistory[historyIndex] = Math.max(0, PypsenClient.getLastPing());
        historyIndex = (historyIndex + 1) % tpsHistory.length;
    }

    private static boolean[] readModuleStates() {
        moduleState[0] = PypsenClient.speedOn;
        moduleState[1] = PypsenClient.auraOn;
        moduleState[2] = PypsenClient.hitboxOn;
        moduleState[3] = PypsenClient.flyOn;
        moduleState[4] = PypsenClient.xrayOn;
        moduleState[5] = PypsenClient.velocityOn;
        moduleState[6] = PypsenClient.aimOn;
        moduleState[7] = PypsenClient.visualsOn;
        moduleState[8] = PypsenClient.strafeOn;
        moduleState[9] = PypsenClient.noclipOn;
        moduleState[10] = PypsenClient.antiFlagOn;
        moduleState[11] = PypsenClient.autoClickerOn;
        moduleState[12] = PypsenClient.triggerBotOn;
        moduleState[13] = PypsenClient.espOn;
        moduleState[14] = PypsenClient.autoTotemOn;
        moduleState[15] = PypsenClient.aimLockOn;
        moduleState[16] = PypsenClient.spiderOn;
        moduleState[17] = PypsenClient.noWebOn;
        moduleState[18] = PypsenClient.freezeOn;
        moduleState[19] = PypsenClient.airJumpOn;
        moduleState[20] = PypsenClient.noFallOn;
        moduleState[21] = PypsenClient.jesusOn;
        moduleState[22] = PypsenClient.fullBrightOn;
        moduleState[23] = PypsenClient.nameHiderOn;
        moduleState[24] = PypsenClient.ambientOn;
        moduleState[25] = PypsenClient.spinOn;
        moduleState[26] = PypsenClient.baseFinderOn;
        moduleState[27] = PypsenFeatures.aiAuraOn;
        moduleState[28] = PypsenFeatures.crystalAuraOn;
        moduleState[29] = PypsenFeatures.fakeLagOn;
        moduleState[30] = PypsenFeatures.autoEatOn;
        moduleState[31] = PypsenFeatures.spiderProOn;
        moduleState[32] = PypsenFeatures.noclipProOn;
        moduleState[33] = PypsenFeatures.stealthOn;
        return moduleState;
    }

    private static void trackModules(long now) {
        boolean[] current = readModuleStates();
        if (!moduleStateReady) {
            System.arraycopy(current, 0, lastModuleState, 0, current.length);
            for (int i = 0; i < current.length; i++) {
                if (current[i]) moduleOnAt[i] = now - 1000L;
            }
            moduleStateReady = true;
            return;
        }
        for (int i = 0; i < current.length; i++) {
            if (current[i] == lastModuleState[i]) continue;
            lastModuleState[i] = current[i];
            if (current[i]) {
                moduleOnAt[i] = now;
                pushToast(THEME_MODULES[i] + " ON", themeColor(0f, 1f));
            } else {
                pushToast(THEME_MODULES[i] + " OFF", 0xFFFF5555);
            }
        }
    }

    private static void trackClicks(MinecraftClient mc, long now) {
        long handle = mc.getWindow().getHandle();
        boolean left = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean right = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        if (left && !leftDown) leftClicks.add(now);
        if (right && !rightDown) rightClicks.add(now);
        leftDown = left;
        rightDown = right;
        while (!leftClicks.isEmpty() && now - leftClicks.get(0) > 1000L) leftClicks.remove(0);
        while (!rightClicks.isEmpty() && now - rightClicks.get(0) > 1000L) rightClicks.remove(0);
    }

    private static void scanHealth(MinecraftClient mc, long now) {
        if (!damageNumbersOn && !killEffectsOn && !hitSplashOn) {
            lastHealth.clear();
            return;
        }
        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof LivingEntity living) || entity == mc.player) {
                lastHealth.remove(entity.getId());
                continue;
            }
            if (mc.player.distanceTo(entity) > 48f) continue;
            float hp = living.getHealth();
            Float previous = lastHealth.put(entity.getId(), hp);
            if (previous == null || hp >= previous - 0.05f) continue;

            float dealt = previous - hp;
            double ex = entity.getX(), ey = entity.getY() + entity.getHeight() * 0.75, ez = entity.getZ();
            if (damageNumbersOn) {
                damageNumbers.add(new DamageNumber(ex, ey, ez, dealt, dealt >= 6f));
            }
            if (hitSplashOn) splashes.add(new Splash(ex, ey, ez));
            if (hp <= 0f) onKill(living);
            if (lastHealth.size() > 512) lastHealth.clear();
        }
    }

    /** Registers a kill visual exactly once, from either the aura hook or the HP scan. */
    public static void onKill(LivingEntity entity) {
        if (entity == null || !killedIds.add(entity.getId())) return;
        if (killedIds.size() > 128) killedIds.clear();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (killEffectsOn) {
            killEffects.add(new KillFx(entity.getX(), entity.getY() + entity.getHeight() * 0.75, entity.getZ(),
                    entity.getName().getString()));
            if (mc.world != null) spawnKillParticles(mc, entity);
        }
        pushToast("Killed " + entity.getName().getString(), 0xFFFFD166);
    }

    private static void spawnKillParticles(MinecraftClient mc, Entity entity) {
        for (int i = 0; i < 22; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double radius = 0.2 + random.nextDouble() * 1.2;
            mc.world.addParticle(net.minecraft.particle.ParticleTypes.END_ROD,
                    entity.getX() + Math.cos(angle) * radius,
                    entity.getY() + random.nextDouble() * entity.getHeight(),
                    entity.getZ() + Math.sin(angle) * radius,
                    0, 0.04, 0);
        }
        for (int i = 0; i < 10; i++) {
            mc.world.addParticle(net.minecraft.particle.ParticleTypes.ELECTRIC_SPARK,
                    entity.getX(), entity.getY() + entity.getHeight() * 0.5, entity.getZ(),
                    (random.nextDouble() - 0.5) * 0.4, random.nextDouble() * 0.3, (random.nextDouble() - 0.5) * 0.4);
        }
    }

    private static void updateTrail(MinecraftClient mc, long now) {
        if (!trailsOn) {
            trail.clear();
            return;
        }
        if (now - lastTrailSample < 50L) return;
        lastTrailSample = now;
        Vec3d pos = new Vec3d(mc.player.getX(), mc.player.getY(), mc.player.getZ());
        if (!trail.isEmpty()) {
            TrailPoint last = trail.get(trail.size() - 1);
            double dx = pos.x - last.x, dz = pos.z - last.z;
            if (dx * dx + dz * dz < 0.02) return;
        }
        trail.add(new TrailPoint(pos.x, pos.y + 0.12, pos.z, now));
        while (trail.size() > 36) trail.remove(0);
    }

    private static void spawnTrailParticles(MinecraftClient mc) {
        if (!trailsOn) return;
        Vec3d v = mc.player.getVelocity();
        if (Math.abs(v.x) + Math.abs(v.z) < 0.06) return;
        if ((System.currentTimeMillis() / 40L) % 2L != 0L) return;
        mc.world.addParticle(net.minecraft.particle.ParticleTypes.END_ROD,
                mc.player.getX() + (random.nextDouble() - 0.5) * 0.5,
                mc.player.getY() + 0.08,
                mc.player.getZ() + (random.nextDouble() - 0.5) * 0.5,
                0, 0.01, 0);
    }

    private static void prune(long now) {
        damageNumbers.removeIf(d -> now - d.start > 900L);
        killEffects.removeIf(k -> now - k.start > 1800L);
        splashes.removeIf(s -> now - s.start > 350L);
        toasts.removeIf(t -> now - t.start > 3200L);
        while (trail.size() > 36) trail.remove(0);
        while (!toasts.isEmpty() && toasts.size() > 5) toasts.remove(0);
    }

    private static void pushToast(String text, int rgb) {
        if (!toastsOn) return;
        toasts.add(new Toast(text, rgb));
        while (toasts.size() > 5) toasts.remove(0);
    }

    // ══════════════════════════════════════════════════════════════════
    // RENDER
    // ══════════════════════════════════════════════════════════════════

    public static void render(DrawContext ctx, MinecraftClient mc, float tickDelta) {
        if (!overlayOn || mc.player == null || mc.world == null) return;
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();
        long now = System.currentTimeMillis();

        if (vignetteOn) drawVignette(ctx, sw, sh, 0xFF000000, 0.16f);
        if (lowHpPulseOn && mc.player.getHealth() + mc.player.getAbsorptionAmount() <= 6f && !mc.player.isCreative()) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(now / 180.0);
            drawVignette(ctx, sw, sh, 0xFFFF2020, 0.05f + pulse * 0.10f);
        }
        if (auroraOn) drawAurora(ctx, sw, sh, now);

        View view = makeView(mc);
        if (view != null) {
            drawTrail(ctx, view, now);
            drawWorldEffects(ctx, mc, view, now);
            if (nameTagsOn) drawNameTags(ctx, mc, view, now);
        }
        if (targetRingOn) drawTargetRing(ctx, mc, now);

        if (watermarkOn) drawWatermark(ctx, mc, sw, now);
        if (modListOn) drawModuleList(ctx, mc, sw, sh, now);
        if (radarOn) drawRadar(ctx, mc, sw, sh, now);
        if (keystrokesOn) drawKeystrokes(ctx, mc, sh, now);
        if (graphOn) drawGraph(ctx, mc, sh, now);
        if (itemHudOn) drawItemHud(ctx, mc, sw, sh, now);
        if (comboOverlayOn) drawCombo(ctx, mc, sw, sh, now);
        if (toastsOn) drawToasts(ctx, mc, sw, now);
    }

    // ── BACKGROUND / SCREEN EFFECTS ──

    private static void drawVignette(DrawContext ctx, int sw, int sh, int rgb, float strength) {
        int bands = 14;
        for (int i = 0; i < bands; i++) {
            float t = i / (float) bands;
            float alpha = strength * (1f - t) * (1f - t);
            int color = withAlpha(rgb, alpha);
            int inset = (int) ((i + 1) * Math.max(1f, Math.min(sw, sh) * 0.012f));
            ctx.fill(0, 0, sw, Math.max(1, inset), color);
            ctx.fill(0, sh - Math.max(1, inset), sw, sh, color);
            ctx.fill(0, 0, Math.max(1, inset), sh, color);
            ctx.fill(sw - Math.max(1, inset), 0, sw, sh, color);
        }
    }

    private static void drawAurora(DrawContext ctx, int sw, int sh, long now) {
        float time = (now % 12000L) / 12000f;
        int bands = 12;
        int height = (int) (sh * 0.30f);
        for (int i = 0; i < bands; i++) {
            float t = i / (float) bands;
            int x1 = (int) (sw * t) - 20;
            int x2 = (int) (sw * (t + 1f / bands)) + 20;
            float wave = (float) Math.sin((time + t) * Math.PI * 2f) * 0.5f + 0.5f;
            int color = themeColor(t * 0.3f, 0.05f + wave * 0.05f);
            int h = (int) (height * (0.45f + wave * 0.55f));
            ctx.fill(x1, 0, Math.min(sw, x2), h, color);
            ctx.fill(x1, sh - (int) (h * 0.35f), Math.min(sw, x2), sh, withAlpha(color, 0.025f));
        }
    }

    // ── WORLD-SPACE EFFECTS ──

    private static View makeView(MinecraftClient mc) {
        Camera camera = mc.gameRenderer.getCamera();
        if (!camera.isReady()) return null;
        View v = new View();
        v.cam = camera.getPos();
        v.right = camera.getDiagonalPlane();
        v.up = camera.getVerticalPlane();
        v.forward = camera.getHorizontalPlane();
        v.sw = mc.getWindow().getScaledWidth();
        v.sh = mc.getWindow().getScaledHeight();
        double half = Math.toRadians(mc.options.getFov().getValue().floatValue()) * 0.5;
        v.focal = (v.sh * 0.5) / Math.tan(half);
        if (!Double.isFinite(v.focal) || v.focal <= 0 || half >= Math.PI * 0.5) return null;
        return v;
    }

    private static float[] project(View v, double x, double y, double z) {
        double rx = x - v.cam.x, ry = y - v.cam.y, rz = z - v.cam.z;
        double cx = rx * v.right.x + ry * v.right.y + rz * v.right.z;
        double cy = rx * v.up.x + ry * v.up.y + rz * v.up.z;
        double cz = rx * v.forward.x + ry * v.forward.y + rz * v.forward.z;
        if (cz <= 0.1) return null;
        float sx = (float) (v.sw * 0.5 + (cx / cz) * v.focal);
        float sy = (float) (v.sh * 0.5 - (cy / cz) * v.focal);
        if (sx < -2048f || sx > v.sw + 2048f || sy < -2048f || sy > v.sh + 2048f) return null;
        return new float[]{sx, sy, (float) cz};
    }

    private static void drawWorldEffects(DrawContext ctx, MinecraftClient mc, View v, long now) {
        for (DamageNumber d : damageNumbers) {
            float progress = (now - d.start) / 900f;
            if (progress < 0f || progress > 1f) continue;
            float[] p = project(v, d.x, d.y + progress * 0.7, d.z);
            if (p == null) continue;
            float alpha = 1f - progress * progress;
            String text = d.value >= 1f ? String.valueOf(Math.round(d.value)) : String.format(Locale.ROOT, "%.1f", d.value);
            int color = d.crit ? 0xFFFFD166 : themeColor(0.1f, 1f);
            int x = (int) p[0];
            int y = (int) (p[1] - progress * 24);
            int glow = withAlpha(color, alpha * 0.35f);
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(text), x - textWidth(mc, text) / 2 - 1, y, glow);
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(text), x - textWidth(mc, text) / 2 + 1, y, glow);
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(text), x - textWidth(mc, text) / 2, y,
                    withAlpha(color, alpha));
        }
        for (Splash s : splashes) {
            float progress = (now - s.start) / 350f;
            if (progress < 0f || progress > 1f) continue;
            float[] p = project(v, s.x, s.y, s.z);
            if (p == null) continue;
            int cx = (int) p[0], cy = (int) p[1];
            float alpha = 1f - progress;
            int color = withAlpha(themeColor(0f, 1f), alpha);
            for (int i = 0; i < 8; i++) {
                double angle = i * Math.PI / 4 + progress * 0.6;
                double inner = 4 + progress * 10;
                double outer = 14 + progress * 22;
                int x1 = cx + (int) (Math.cos(angle) * inner);
                int y1 = cy + (int) (Math.sin(angle) * inner);
                int x2 = cx + (int) (Math.cos(angle) * outer);
                int y2 = cy + (int) (Math.sin(angle) * outer);
                line(ctx, x1, y1, x2, y2, color);
            }
            ctx.fill(cx - 1, cy - 1, cx + 2, cy + 2, withAlpha(0xFFFFFFFF, alpha));
        }
        for (KillFx k : killEffects) {
            float progress = (now - k.start) / 1800f;
            if (progress < 0f || progress > 1f) continue;
            float[] p = project(v, k.x, k.y, k.z);
            if (p == null) continue;
            int cx = (int) p[0], cy = (int) p[1];
            float alpha = 1f - progress;
            int radius = (int) (16 + progress * 54);
            int color = withAlpha(0xFFFFD166, alpha);
            for (int i = 0; i < 28; i++) {
                double angle = i * Math.PI * 2 / 28 + progress * 1.4;
                int x = cx + (int) (Math.cos(angle) * radius);
                int y = cy + (int) (Math.sin(angle) * radius);
                ctx.fill(x - 1, y - 1, x + 2, y + 2, color);
            }
            String title = "KILL";
            int tw = textWidth(mc, title);
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(title),
                    cx - tw / 2, cy - 20 - (int) (progress * 30), withAlpha(0xFFFFFFFF, alpha));
            String name = k.name;
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(name),
                    cx - textWidth(mc, name) / 2, cy - 9 - (int) (progress * 30), withAlpha(0xFFFFD166, alpha));
        }
    }

    private static void drawTrail(DrawContext ctx, View v, long now) {
        if (trail.size() < 2) return;
        float[] previous = null;
        for (TrailPoint point : trail) {
            float[] p = project(v, point.x, point.y, point.z);
            if (p != null && previous != null) {
                float age = MathHelper.clamp((now - point.time) / 1200f, 0f, 1f);
                int color = withAlpha(themeColor(age * 0.4f, 1f), (1f - age) * 0.55f);
                line(ctx, (int) previous[0], (int) previous[1], (int) p[0], (int) p[1], color);
                ctx.fill((int) p[0] - 1, (int) p[1] - 1, (int) p[0] + 1, (int) p[1] + 1,
                        withAlpha(0xFFFFFFFF, (1f - age) * 0.35f));
            }
            previous = p;
        }
    }

    private static void drawNameTags(DrawContext ctx, MinecraftClient mc, View v, long now) {
        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof PlayerEntity player) || e == mc.player || !player.isAlive() || player.isSpectator()) continue;
            double dist = mc.player.distanceTo(player);
            if (dist > 72f) continue;
            float[] p = project(v, player.getX(), player.getY() + player.getHeight() + 0.45, player.getZ());
            if (p == null) continue;
            boolean friend = PypsenClient.friends.contains(player.getName().getString());
            String name = PypsenFeatures.label(player.getName().getString(), "Player");
            String sub = String.format(Locale.ROOT, "%.1f HP  %.0fm", player.getHealth(), dist);
            int w = Math.max(textWidth(mc, name), textWidth(mc, sub)) + 12;
            int x = (int) p[0] - w / 2;
            int y = (int) p[1];
            float alpha = MathHelper.clamp(1.4f - (float) dist / 72f, 0.25f, 1f);
            int accent = friend ? 0xFF55FF55 : 0xFFFF5577;
            rounded(ctx, x, y, x + w, y + 24, 4, withAlpha(0x000000, alpha * 0.65f));
            ctx.fill(x, y, x + 2, y + 24, withAlpha(accent, alpha));
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(name), x + 5, y + 3,
                    withAlpha(0xFFFFFFFF, alpha));
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(sub), x + 5, y + 13,
                    withAlpha(0xFFAAAAAA, alpha));
            int barW = w - 8;
            ctx.fill(x + 4, y + 21, x + 4 + barW, y + 23, withAlpha(0x000000, alpha * 0.7f));
            float ratio = MathHelper.clamp(player.getHealth() / Math.max(1f, player.getMaxHealth()), 0f, 1f);
            ctx.fill(x + 4, y + 21, x + 4 + (int) (barW * ratio), y + 23, withAlpha(accent, alpha));
        }
    }

    private static void drawTargetRing(DrawContext ctx, MinecraftClient mc, long now) {
        LivingEntity target = currentTarget(mc);
        if (target == null) return;
        Camera camera = mc.gameRenderer.getCamera();
        if (!camera.isReady()) return;
        View v = makeView(mc);
        if (v == null) return;
        float[] p = project(v, target.getX(), target.getY() + target.getHeight() * 0.5, target.getZ());
        if (p == null) return;
        int cx = (int) p[0], cy = (int) p[1];
        float radius = MathHelper.clamp(28f - (float) p[2] * 0.15f, 16f, 34f);
        float spin = (now % 5000L) / 5000f * 360f;
        int segments = 28;
        for (int i = 0; i < segments; i++) {
            double angle = Math.toRadians(spin + i * (360f / segments));
            float size = i % 4 == 0 ? 2.2f : 1.2f;
            int color = themeColor(i / (float) segments * 0.5f, 0.9f);
            int x = cx + (int) (Math.cos(angle) * radius);
            int y = cy + (int) (Math.sin(angle) * radius);
            ctx.fill(x - (int) size, y - (int) size, x + (int) size + 1, y + (int) size + 1, color);
        }
        int bracket = (int) radius + 8;
        int len = 8;
        int color = themeColor(0.2f, 1f);
        line(ctx, cx - bracket, cy - bracket, cx - bracket + len, cy - bracket, color);
        line(ctx, cx - bracket, cy - bracket, cx - bracket, cy - bracket + len, color);
        line(ctx, cx + bracket, cy - bracket, cx + bracket - len, cy - bracket, color);
        line(ctx, cx + bracket, cy - bracket, cx + bracket, cy - bracket + len, color);
        line(ctx, cx - bracket, cy + bracket, cx - bracket + len, cy + bracket, color);
        line(ctx, cx - bracket, cy + bracket, cx - bracket, cy + bracket - len, color);
        line(ctx, cx + bracket, cy + bracket, cx + bracket - len, cy + bracket, color);
        line(ctx, cx + bracket, cy + bracket, cx + bracket, cy + bracket - len, color);

        int barW = 48;
        int bx = cx - barW / 2;
        int by = cy + (int) radius + 14;
        float ratio = MathHelper.clamp(target.getHealth() / Math.max(1f, target.getMaxHealth()), 0f, 1f);
        ctx.fill(bx, by, bx + barW, by + 4, 0xB0000000);
        int hpWidth = (int) (barW * ratio);
        if (hpWidth > 0) {
            gradientH(ctx, bx, by, bx + hpWidth, by + 4,
                    themeColor(0f, 1f), themeColor(0.5f, 1f));
        }
        String hp = String.format(Locale.ROOT, "%.1f", target.getHealth());
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(hp), cx - textWidth(mc, hp) / 2, by - 10,
                withAlpha(0xFFFFFFFF, 0.9f));
    }

    // ── PANELS ──

    private static void drawWatermark(DrawContext ctx, MinecraftClient mc, int sw, long now) {
        int w = 162;
        int x = sw - w - 8;
        int y = 8;
        rounded(ctx, x - 2, y - 2, x + w + 2, y + 28, 5, withAlpha(themeColor(0f, 1f), 0.08f));
        rounded(ctx, x, y, x + w, y + 26, 4, 0xD8070B14);
        ctx.fill(x, y, x + w, y + 1, withAlpha(themeColor(0f, 1f), 0.75f));

        int cx = x + 6;
        String title = "PYPSEN";
        for (int i = 0; i < title.length(); i++) {
            String ch = String.valueOf(title.charAt(i));
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(ch), cx, y + 6, themeColor(i * 0.05f, 1f));
            cx += textWidth(mc, ch);
        }
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(" v2"), cx + 1, y + 6, 0xFFFFFFFF);
        String pro = "PRO";
        int px = x + w - textWidth(mc, pro) - 7;
        float pulse = 0.55f + 0.45f * (float) Math.sin(now / 260.0);
        ctx.fill(px - 6, y + 9, px - 3, y + 12, withAlpha(themeColor(0.4f, 1f), pulse));
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(pro), px, y + 6, withAlpha(0xFFDDDDDD, 0.9f));
        // moving underline
        int lineW = 34;
        int travel = (int) ((now / 14L) % (w + lineW)) - lineW;
        int lx = x + Math.max(0, Math.min(w - lineW, travel));
        ctx.fill(lx, y + 24, lx + lineW, y + 25, themeColor(0.5f, 0.85f));
    }

    private static void drawModuleList(DrawContext ctx, MinecraftClient mc, int sw, int sh, long now) {
        boolean[] states = readModuleStates();
        List<Integer> enabled = new ArrayList<>();
        for (int i = 0; i < states.length; i++) if (states[i]) enabled.add(i);
        enabled.sort(Comparator.comparingInt(i -> -THEME_MODULES[i].length()));

        int maxRows = Math.max(3, (sh - 150) / 16);
        int y = 42;
        int shown = 0;
        for (int index : enabled) {
            if (shown >= maxRows) break;
            float age = MathHelper.clamp((now - moduleOnAt[index]) / 220f, 0f, 1f);
            float ease = 1f - (1f - age) * (1f - age);
            String name = THEME_MODULES[index];
            int w = textWidth(mc, name) + 16;
            int x = sw - 8 - w + (int) ((1f - ease) * 44f);
            int color = withAlpha(themeColor(index * 0.045f, 1f), 0.85f * ease);
            int bg = withAlpha(0xFF0A0F18, 0.72f * ease);
            rounded(ctx, x, y, x + w, y + 14, 3, bg);
            ctx.fill(x, y, x + 2, y + 14, color);
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(name), x + 7, y + 3, withAlpha(0xFFFFFFFF, ease));
            y += 16;
            shown++;
        }
        if (enabled.size() > shown) {
            String more = "+" + (enabled.size() - shown) + " more";
            int w = textWidth(mc, more) + 10;
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(more), sw - 8 - w + 4, y + 1,
                    withAlpha(0xFF888888, 0.9f));
        }
    }

    private static void drawRadar(DrawContext ctx, MinecraftClient mc, int sw, int sh, long now) {
        int radius = 46;
        int cx = sw - radius - 12;
        int cy = sh - radius - 12;
        int accent = themeColor(0f, 1f);
        // soft halo
        for (int i = 3; i >= 1; i--) {
            filledCircle(ctx, cx, cy, radius + i * 3, withAlpha(accent, 0.025f * i));
        }
        filledCircle(ctx, cx, cy, radius + 2, withAlpha(accent, 0.5f));
        filledCircle(ctx, cx, cy, radius, 0xD0070B14);
        circle(ctx, cx, cy, radius, withAlpha(accent, 0.55f), 72, 1);
        circle(ctx, cx, cy, radius / 2, withAlpha(accent, 0.18f), 48, 1);
        ctx.fill(cx - radius, cy, cx + radius, cy + 1, withAlpha(accent, 0.14f));
        ctx.fill(cx, cy - radius, cx + 1, cy + radius, withAlpha(accent, 0.14f));

        double sweep = (now % 3600L) / 3600.0 * Math.PI * 2;
        for (int i = 0; i < 12; i++) {
            double angle = sweep - i * 0.035;
            int x = cx + (int) (Math.cos(angle) * radius);
            int y = cy + (int) (Math.sin(angle) * radius);
            line(ctx, cx, cy, x, y, withAlpha(accent, 0.16f * (1f - i / 12f)));
        }

        float yaw = (float) Math.toRadians(mc.player.getYaw());
        double cos = Math.cos(yaw), sin = Math.sin(yaw);
        for (Entity e : mc.world.getEntities()) {
            if (e == mc.player || !(e instanceof LivingEntity) || !e.isAlive()) continue;
            double dx = e.getX() - mc.player.getX();
            double dz = e.getZ() - mc.player.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist > radarRange) continue;
            double rx = dx * cos + dz * sin;
            double rz = -dx * sin + dz * cos;
            int px = cx + (int) (rx / radarRange * radius);
            int py = cy - (int) (rz / radarRange * radius);
            boolean friend = PypsenClient.friends.contains(e.getName().getString());
            boolean player = e instanceof PlayerEntity;
            int color = friend ? 0xFF55FF55 : player ? 0xFFFF4D6D : 0xFFFFA53D;
            int size = player ? 2 : 1;
            ctx.fill(px - size, py - size, px + size + 1, py + size + 1, color);
            if (player) ctx.fill(px - 1, py - 1, px + 2, py + 2, withAlpha(0xFFFFFFFF, 0.5f));
        }
        int nx = cx + (int) (Math.sin(yaw) * radius) - 2;
        int ny = cy - (int) (Math.cos(yaw) * radius) - 2;
        ctx.fill(nx, ny, nx + 4, ny + 4, 0xFFFF5555);
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal("N"), cx - 2, cy - radius - 12,
                withAlpha(0xFFFF7777, 0.9f));
        String range = String.format(Locale.ROOT, "%.0fm", radarRange);
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(range),
                cx - textWidth(mc, range) / 2, cy + radius - 11, withAlpha(0xFFAAAAAA, 0.8f));
    }

    private static void drawKeystrokes(DrawContext ctx, MinecraftClient mc, int sh, long now) {
        int x = 8;
        int y = sh - 74;
        var p = mc.player;
        boolean w = p.input.movementForward > 0.01f;
        boolean s = p.input.movementForward < -0.01f;
        boolean a = p.input.movementSideways > 0.01f;
        boolean d = p.input.movementSideways < -0.01f;
        boolean space = mc.options.jumpKey.isPressed();
        boolean shift = mc.options.sneakKey.isPressed();
        boolean lmb = mc.options.attackKey.isPressed();
        boolean rmb = mc.options.useKey.isPressed();

        rounded(ctx, x - 4, y - 4, x + 100, y + 70, 6, 0xB0070B14);
        ctx.fill(x - 4, y - 4, x + 100, y - 3, withAlpha(themeColor(0f, 1f), 0.6f));
        key(ctx, mc, x + 36, y, 22, 16, "W", w);
        key(ctx, mc, x + 12, y + 18, 22, 16, "A", a);
        key(ctx, mc, x + 36, y + 18, 22, 16, "S", s);
        key(ctx, mc, x + 60, y + 18, 22, 16, "D", d);
        key(ctx, mc, x + 8, y + 36, 34, 14, "SPACE", space);
        key(ctx, mc, x + 44, y + 36, 34, 14, "SHIFT", shift);
        key(ctx, mc, x + 8, y + 52, 34, 14, "LMB " + leftClicks.size(), lmb);
        key(ctx, mc, x + 44, y + 52, 34, 14, "RMB " + rightClicks.size(), rmb);
    }

    private static void key(DrawContext ctx, MinecraftClient mc, int x, int y, int w, int h, String label, boolean down) {
        int accent = themeColor(0f, 1f);
        rounded(ctx, x, y, x + w, y + h, 3, down ? withAlpha(accent, 0.72f) : 0xB0181E2A);
        if (!down) ctx.fill(x, y + h - 1, x + w, y + h, withAlpha(accent, 0.18f));
        int color = down ? 0xFFFFFFFF : 0xFFBFC6D4;
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(label),
                x + (w - textWidth(mc, label)) / 2, y + (h - 8) / 2, color);
    }

    private static void drawGraph(DrawContext ctx, MinecraftClient mc, int sh, long now) {
        int x = 8;
        int y = sh - 126;
        int w = 96;
        int h = 44;
        rounded(ctx, x - 4, y - 4, x + w + 4, y + h + 6, 6, 0xB0070B14);
        ctx.fill(x - 4, y - 4, x + w + 4, y - 3, withAlpha(themeColor(0f, 1f), 0.6f));
        float tps = PypsenClient.getCurrentTps();
        int ping = PypsenClient.getLastPing();
        String line1 = "TPS " + String.format(Locale.ROOT, "%.1f", tps);
        String line2 = "PING " + (ping < 0 ? "--" : ping) + "ms";
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(line1), x, y - 1, 0xFF77FF9A);
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(line2), x, y + 8, 0xFF66D9FF);

        ctx.fill(x, y + 18, x + w, y + 19, 0x22FFFFFF);
        ctx.fill(x, y + 30, x + w, y + 31, 0x22FFFFFF);
        drawHistory(ctx, x, y + 18, w, 24, tpsHistory, 20f, 0xFF77FF9A);
        drawHistory(ctx, x, y + 18, w, 24, pingHistory, 200f, 0xFF66D9FF);
    }

    private static void drawHistory(DrawContext ctx, int x, int y, int w, int h, float[] data, float max, int color) {
        int count = data.length;
        float[] previous = null;
        for (int i = 0; i < count; i++) {
            int index = (historyIndex + i) % count;
            float value = MathHelper.clamp(data[index], 0f, max);
            float px = x + (float) i / (count - 1) * w;
            float py = y + h - (value / max) * h;
            if (previous != null) {
                line(ctx, (int) previous[0], (int) previous[1], (int) px, (int) py, withAlpha(color, 0.8f));
            }
            previous = new float[]{px, py};
        }
    }

    private static void drawItemHud(DrawContext ctx, MinecraftClient mc, int sw, int sh, long now) {
        ItemStack stack = mc.player.getMainHandStack();
        if (stack.isEmpty()) return;
        String name = stack.getName().getString();
        if (stack.getCount() > 1) name += " x" + stack.getCount();
        int w = Math.max(86, textWidth(mc, name) + 14);
        int x = sw / 2 - w / 2;
        int y = sh - 54;
        rounded(ctx, x, y, x + w, y + (stack.getMaxDamage() > 0 ? 20 : 14), 4, 0xB0070B14);
        ctx.fill(x, y, x + 2, y + (stack.getMaxDamage() > 0 ? 20 : 14), withAlpha(themeColor(0f, 1f), 0.8f));
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(name), x + 6, y + 3, 0xFFFFFFFF);
        if (stack.getMaxDamage() > 0) {
            int damage = stack.getDamage();
            int maxDamage = Math.max(1, stack.getMaxDamage());
            int barW = w - 10;
            float ratio = MathHelper.clamp(1f - damage / (float) maxDamage, 0f, 1f);
            ctx.fill(x + 5, y + 13, x + 5 + barW, y + 16, 0x90000000);
            int color = ratio > 0.5f ? 0xFF55FF77 : ratio > 0.2f ? 0xFFFFD166 : 0xFFFF5555;
            ctx.fill(x + 5, y + 13, x + 5 + (int) (barW * ratio), y + 16, color);
        }
    }

    private static void drawCombo(DrawContext ctx, MinecraftClient mc, int sw, int sh, long now) {
        int combo = PypsenFeatures.comboCount();
        if (combo < 2) return;
        float age = MathHelper.clamp((now - PypsenFeatures.comboLastHit()) / 900f, 0f, 1f);
        float scale = 1f + (1f - age) * 0.35f;
        String text = "COMBO x" + combo;
        int w = textWidth(mc, text);
        int x = sw / 2 - w / 2;
        int y = (int) (sh * 0.18f);
        int color = themeColor(0.15f, 1f);
        for (int i = 0; i < 4; i++) {
            int off = (int) (Math.cos(i * Math.PI / 2) * 2 * scale);
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(text), x + off, y, withAlpha(color, 0.28f));
        }
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(text), x, y, 0xFFFFFFFF);
    }

    private static void drawToasts(DrawContext ctx, MinecraftClient mc, int sw, long now) {
        int y = 8;
        for (Toast toast : toasts) {
            float age = now - toast.start;
            if (age > 3200f) continue;
            float in = MathHelper.clamp(age / 180f, 0f, 1f);
            float out = MathHelper.clamp((3200f - age) / 300f, 0f, 1f);
            float alpha = in * out;
            int w = textWidth(mc, toast.text) + 26;
            int x = sw / 2 - w / 2;
            int slide = (int) ((1f - in) * 26f);
            rounded(ctx, x, y - slide, x + w, y + 18 - slide, 4, withAlpha(0xFF070B14, 0.85f * alpha));
            ctx.fill(x, y - slide, x + 3, y + 18 - slide, withAlpha(toast.rgb, alpha));
            ctx.fill(x + 8, y + 7 - slide, x + 11, y + 10 - slide, withAlpha(toast.rgb, alpha));
            ctx.drawTextWithShadow(mc.textRenderer, Text.literal(toast.text), x + 15, y + 5 - slide,
                    withAlpha(0xFFFFFFFF, alpha));
            y += 22;
        }
    }

    // ══════════════════════════════════════════════════════════════════
    // DRAW HELPERS
    // ══════════════════════════════════════════════════════════════════

    private static int textWidth(MinecraftClient mc, String text) {
        return mc.textRenderer.getWidth(Text.literal(text));
    }

    private static int hsv(float h, float s, float v) {
        h = ((h % 1f) + 1f) % 1f;
        int i = (int) (h * 6f);
        float f = h * 6f - i;
        float p = v * (1f - s);
        float q = v * (1f - f * s);
        float t = v * (1f - (1f - f) * s);
        float r, g, b;
        switch (i % 6) {
            case 0 -> { r = v; g = t; b = p; }
            case 1 -> { r = q; g = v; b = p; }
            case 2 -> { r = p; g = v; b = t; }
            case 3 -> { r = p; g = q; b = v; }
            case 4 -> { r = t; g = p; b = v; }
            default -> { r = v; g = p; b = q; }
        }
        return ((int) (r * 255f) << 16) | ((int) (g * 255f) << 8) | (int) (b * 255f);
    }

    private static float phase() {
        return (System.currentTimeMillis() % 9000L) / 9000f;
    }

    private static int themeColor(float offset, float alpha) {
        float p = (phase() + offset) % 1f;
        int rgb;
        switch (theme) {
            case 1 -> rgb = hsv(0.02f + p * 0.13f, 0.78f, 1f);          // Sunset
            case 2 -> rgb = hsv(p < 0.5f ? 0.88f : 0.53f, 0.72f, 1f);   // Cyber
            case 3 -> rgb = hsv(0.83f + p * 0.10f, 0.55f, 1f);          // Candy
            case 4 -> rgb = hsv(0.58f, 0.05f, 0.95f);                   // Mono
            case 5 -> rgb = hsv(p, 0.85f, 1f);                          // Rainbow
            default -> rgb = hsv(0.42f + (float) Math.sin(p * Math.PI * 2f) * 0.10f, 0.62f, 1f); // Aurora
        }
        return withAlpha(rgb, alpha);
    }

    private static int withAlpha(int rgb, float alpha) {
        int a = MathHelper.clamp((int) (alpha * 255f), 0, 255);
        return (a << 24) | (rgb & 0x00FFFFFF);
    }

    private static int mix(int c1, int c2, float t) {
        int a = (int) MathHelper.lerp(t, (c1 >>> 24) & 0xFF, (c2 >>> 24) & 0xFF);
        int r = (int) MathHelper.lerp(t, (c1 >> 16) & 0xFF, (c2 >> 16) & 0xFF);
        int g = (int) MathHelper.lerp(t, (c1 >> 8) & 0xFF, (c2 >> 8) & 0xFF);
        int b = (int) MathHelper.lerp(t, c1 & 0xFF, c2 & 0xFF);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static void rounded(DrawContext ctx, int x1, int y1, int x2, int y2, int r, int color) {
        if (x2 <= x1 || y2 <= y1) return;
        r = Math.max(0, Math.min(r, Math.min((x2 - x1) / 2, (y2 - y1) / 2)));
        ctx.fill(x1 + r, y1, x2 - r, y2, color);
        ctx.fill(x1, y1 + r, x1 + r, y2 - r, color);
        ctx.fill(x2 - r, y1 + r, x2, y2 - r, color);
        for (int i = 0; i < r; i++) {
            int cut = (int) Math.round(r - Math.sqrt(Math.max(0.0, r * (double) r - (r - i) * (double) (r - i))));
            ctx.fill(x1 + cut, y1 + i, x1 + r, y1 + i + 1, color);
            ctx.fill(x2 - r, y1 + i, x2 - cut, y1 + i + 1, color);
            int yy = y2 - 1 - i;
            ctx.fill(x1 + cut, yy, x1 + r, yy + 1, color);
            ctx.fill(x2 - r, yy, x2 - cut, yy + 1, color);
        }
    }

    private static void gradientH(DrawContext ctx, int x1, int y1, int x2, int y2, int left, int right) {
        int width = Math.max(1, x2 - x1);
        int bands = Math.max(1, Math.min(48, width / 3));
        float denominator = Math.max(1, bands - 1);
        for (int i = 0; i < bands; i++) {
            int xa = x1 + width * i / bands;
            int xb = x1 + width * (i + 1) / bands;
            ctx.fill(xa, y1, xb, y2, mix(left, right, i / denominator));
        }
    }

    private static void filledCircle(DrawContext ctx, int cx, int cy, int radius, int color) {
        for (int y = -radius; y <= radius; y++) {
            int half = (int) Math.sqrt(Math.max(0, radius * (long) radius - (long) y * y));
            ctx.fill(cx - half, cy + y, cx + half + 1, cy + y + 1, color);
        }
    }

    private static void circle(DrawContext ctx, int cx, int cy, int radius, int color, int segments, int thickness) {
        for (int i = 0; i < segments; i++) {
            double angle = i * Math.PI * 2 / segments;
            int x = cx + (int) Math.round(Math.cos(angle) * radius);
            int y = cy + (int) Math.round(Math.sin(angle) * radius);
            ctx.fill(x - thickness, y - thickness, x + thickness + 1, y + thickness + 1, color);
        }
    }

    private static void line(DrawContext ctx, int x0, int y0, int x1, int y1, int color) {
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        int guard = 0;
        while (guard++ < 512) {
            ctx.fill(x0, y0, x0 + 1, y0 + 1, color);
            if (x0 == x1 && y0 == y1) break;
            int e2 = err * 2;
            if (e2 > -dy) { err -= dy; x0 += sx; }
            if (e2 < dx) { err += dx; y0 += sy; }
        }
    }

    private static LivingEntity currentTarget(MinecraftClient mc) {
        LivingEntity target = PypsenClient.getAuraTarget();
        if (target == null) target = PypsenFeatures.getAiTarget();
        if (target == null && mc.crosshairTarget instanceof EntityHitResult hit
                && hit.getEntity() instanceof LivingEntity living) {
            target = living;
        }
        return target != null && target.isAlive() ? target : null;
    }

    // ══════════════════════════════════════════════════════════════════
    // CONFIG
    // ══════════════════════════════════════════════════════════════════

    public static void save(java.io.Writer w) throws IOException {
        w.write("visOverlay=" + overlayOn + "\n");
        w.write("visWatermark=" + watermarkOn + "\n");
        w.write("visModList=" + modListOn + "\n");
        w.write("visRadar=" + radarOn + "\n");
        w.write("visKeystrokes=" + keystrokesOn + "\n");
        w.write("visGraph=" + graphOn + "\n");
        w.write("visToasts=" + toastsOn + "\n");
        w.write("visDamageNumbers=" + damageNumbersOn + "\n");
        w.write("visKillEffects=" + killEffectsOn + "\n");
        w.write("visTrails=" + trailsOn + "\n");
        w.write("visItemHud=" + itemHudOn + "\n");
        w.write("visTargetRing=" + targetRingOn + "\n");
        w.write("visNameTags=" + nameTagsOn + "\n");
        w.write("visAurora=" + auroraOn + "\n");
        w.write("visVignette=" + vignetteOn + "\n");
        w.write("visLowHpPulse=" + lowHpPulseOn + "\n");
        w.write("visHitSplash=" + hitSplashOn + "\n");
        w.write("visCombo=" + comboOverlayOn + "\n");
        w.write("visTheme=" + theme + "\n");
        w.write("visRadarRange=" + radarRange + "\n");
        w.write("visKeyOverlay=" + keyOverlay + "\n");
    }

    public static void load(String key, String value) {
        try {
            switch (key) {
                case "visOverlay" -> overlayOn = Boolean.parseBoolean(value);
                case "visWatermark" -> watermarkOn = Boolean.parseBoolean(value);
                case "visModList" -> modListOn = Boolean.parseBoolean(value);
                case "visRadar" -> radarOn = Boolean.parseBoolean(value);
                case "visKeystrokes" -> keystrokesOn = Boolean.parseBoolean(value);
                case "visGraph" -> graphOn = Boolean.parseBoolean(value);
                case "visToasts" -> toastsOn = Boolean.parseBoolean(value);
                case "visDamageNumbers" -> damageNumbersOn = Boolean.parseBoolean(value);
                case "visKillEffects" -> killEffectsOn = Boolean.parseBoolean(value);
                case "visTrails" -> trailsOn = Boolean.parseBoolean(value);
                case "visItemHud" -> itemHudOn = Boolean.parseBoolean(value);
                case "visTargetRing" -> targetRingOn = Boolean.parseBoolean(value);
                case "visNameTags" -> nameTagsOn = Boolean.parseBoolean(value);
                case "visAurora" -> auroraOn = Boolean.parseBoolean(value);
                case "visVignette" -> vignetteOn = Boolean.parseBoolean(value);
                case "visLowHpPulse" -> lowHpPulseOn = Boolean.parseBoolean(value);
                case "visHitSplash" -> hitSplashOn = Boolean.parseBoolean(value);
                case "visCombo" -> comboOverlayOn = Boolean.parseBoolean(value);
                case "visTheme" -> theme = Integer.parseInt(value);
                case "visRadarRange" -> radarRange = Float.parseFloat(value);
                case "visKeyOverlay" -> keyOverlay = Integer.parseInt(value);
                default -> { }
            }
        } catch (NumberFormatException ignored) {
        }
    }

    public static void clamp() {
        theme = MathHelper.clamp(theme, 0, THEMES.length - 1);
        radarRange = MathHelper.clamp(radarRange, 16f, 128f);
        while (damageNumbers.size() > 80) damageNumbers.remove(0);
        while (killEffects.size() > 12) killEffects.remove(0);
        while (splashes.size() > 24) splashes.remove(0);
    }
}
