package it.maceindicator;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Mace Indicator - Minecraft 26.2, Fabric, SOLO CLIENT.
 *
 * Con la Mace in mano mostra una freccia attorno al mirino:
 *  - ROSSA -> non puoi colpire (troppo lontano e/o caduta insufficiente)
 *  - VERDE -> puoi colpire con lo smash (in range + caduta > 1.5 blocchi)
 *
 * Funziona su qualsiasi server (vanilla, Paper, Fabric...) perche' legge solo
 * lo stato gia' presente sul client e non invia nulla al server.
 */
public class MaceIndicatorClient implements ClientModInitializer {

    // ---- CONFIG ----
    private static final double SEARCH_RADIUS = 16.0;   // raggio ricerca player
    private static final double ATTACK_RANGE = 3.0;     // reach melee survival
    private static final double SMASH_MIN_FALL = 1.5;   // caduta minima per lo smash
    private static final int RING_RADIUS = 45;          // distanza freccia dal mirino (px)

    private static final int RED = 0xFFFF3030;
    private static final int GREEN = 0xFF30FF30;

    @Override
    public void onInitializeClient() {
        HudElementRegistry.attachElementBefore(
                VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath("maceindicator", "mace_hud"),
                (graphics, deltaTracker) -> extract(graphics));
    }

    private static void extract(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer me = mc.player;
        if (me == null || mc.level == null) return;
        if (!me.getMainHandItem().is(Items.MACE)) return;

        // --- player piu' vicino ---
        Vec3 eye = me.getEyePosition();
        AbstractClientPlayer target = null;
        double bestDist = Double.MAX_VALUE;

        for (AbstractClientPlayer other : mc.level.players()) {
            if (other == me || other.isSpectator() || !other.isAlive()) continue;
            double d = distanceToBox(eye, other.getBoundingBox());
            if (d < bestDist && d <= SEARCH_RADIUS) {
                bestDist = d;
                target = other;
            }
        }

        double fall = me.fallDistance;
        boolean fallOk = fall > SMASH_MIN_FALL;
        boolean canHit = target != null && bestDist <= ATTACK_RANGE && fallOk;
        int color = canHit ? GREEN : RED;

        int cx = mc.getWindow().getGuiScaledWidth() / 2;
        int cy = mc.getWindow().getGuiScaledHeight() / 2;

        // --- direzione freccia relativa a dove guardi ---
        double dirX = 0, dirY = -1;
        if (target != null) {
            double dx = target.getX() - me.getX();
            double dz = target.getZ() - me.getZ();
            float targetYaw = (float) (Math.atan2(-dx, dz) * 180.0 / Math.PI);
            float rel = Mth.wrapDegrees(targetYaw - me.getYRot());
            double rad = Math.toRadians(rel);
            dirX = Math.sin(rad);
            dirY = -Math.cos(rad);
        }

        int ax = (int) Math.round(cx + dirX * RING_RADIUS);
        int ay = (int) Math.round(cy + dirY * RING_RADIUS);
        drawArrow(g, ax, ay, dirX, dirY, color);

        // --- testi ---
        String distText = target == null ? "Nessun player" : String.format("%.1f blocchi", bestDist);
        centered(g, mc, distText, cx, cy + RING_RADIUS + 18, color);

        String fallText = String.format("Caduta: %.1f", fall);
        centered(g, mc, fallText, cx, cy + RING_RADIUS + 30, fallOk ? GREEN : RED);

        if (canHit) {
            centered(g, mc, "SMASH!", cx, cy + RING_RADIUS + 42, GREEN);
        }
    }

    private static void centered(GuiGraphicsExtractor g, Minecraft mc, String text, int cx, int y, int color) {
        g.text(mc.font, text, cx - mc.font.width(text) / 2, y, color, true);
    }

    /** Distanza dall'occhio al punto piu' vicino della hitbox (come il reach vanilla). */
    private static double distanceToBox(Vec3 p, AABB box) {
        double x = Mth.clamp(p.x, box.minX, box.maxX);
        double y = Mth.clamp(p.y, box.minY, box.maxY);
        double z = Mth.clamp(p.z, box.minZ, box.maxZ);
        return p.distanceTo(new Vec3(x, y, z));
    }

    /** Freccia disegnata solo con fill() (rettangoli), niente matrici -> piu' robusta tra versioni. */
    private static void drawArrow(GuiGraphicsExtractor g, int cx, int cy, double dx, double dy, int color) {
        double half = 11;
        double tipX = cx + dx * half, tipY = cy + dy * half;
        double tailX = cx - dx * half, tailY = cy - dy * half;

        line(g, tailX, tailY, tipX, tipY, color);

        double ang = Math.toRadians(30);
        double bx = -dx, by = -dy;
        double w1x = bx * Math.cos(ang) - by * Math.sin(ang);
        double w1y = bx * Math.sin(ang) + by * Math.cos(ang);
        double w2x = bx * Math.cos(-ang) - by * Math.sin(-ang);
        double w2y = bx * Math.sin(-ang) + by * Math.cos(-ang);
        double wing = 9;
        line(g, tipX, tipY, tipX + w1x * wing, tipY + w1y * wing, color);
        line(g, tipX, tipY, tipX + w2x * wing, tipY + w2y * wing, color);
    }

    private static void line(GuiGraphicsExtractor g, double x0, double y0, double x1, double y1, int color) {
        int steps = (int) Math.ceil(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
        if (steps == 0) steps = 1;
        for (int i = 0; i <= steps; i++) {
            int x = (int) Math.round(x0 + (x1 - x0) * i / steps);
            int y = (int) Math.round(y0 + (y1 - y0) * i / steps);
            g.fill(x - 1, y - 1, x + 1, y + 1, color);
        }
    }
}
