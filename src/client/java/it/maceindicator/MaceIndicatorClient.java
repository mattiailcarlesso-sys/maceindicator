package it.maceindicator;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Mace Indicator - Minecraft 26.2, Fabric, SOLO CLIENT.
 *
 * Con la Mace in mano disegna nel MONDO (3D) una linea tra te e il player piu' vicino:
 *  - ROSSA -> fuori portata (distanza > ATTACK_RANGE)
 *  - VERDE -> a portata: puoi colpirlo, a terra o in aria non importa
 * Sotto il mirino: distanza, caduta e "SMASH!" quando sei a portata E la caduta basta per lo smash.
 *
 * Non invia nulla al server: usa solo i dati gia' presenti sul client.
 */
public class MaceIndicatorClient implements ClientModInitializer {

    // ---- CONFIG ----
    private static final double SEARCH_RADIUS = 16.0;   // raggio ricerca player
    private static final double ATTACK_RANGE = 3.0;     // reach melee survival
    private static final double SMASH_MIN_FALL = 1.5;   // caduta minima per lo smash
    private static final double LINE_HEIGHT = 0.9;      // altezza della linea dai piedi (petto)
    private static final float LINE_WIDTH = 0.03f;      // spessore della linea (blocchi)

    private static final int RED = ARGB.color(230, 255, 48, 48);
    private static final int GREEN = ARGB.color(230, 48, 255, 48);
    private static final int TEXT_RED = 0xFFFF3030;
    private static final int TEXT_GREEN = 0xFF30FF30;

    /** Dati calcolati una volta per frame e usati da linea 3D e testo HUD. */
    private record Info(Vec3 from, Vec3 to, boolean hasTarget, double dist,
                        double fall, boolean fallOk, boolean inRange, boolean canSmash) {}

    private static volatile Info info = null;

    @Override
    public void onInitializeClient() {
        // 1) calcolo dati (fine dell'extraction del mondo, ho il partial tick)
        LevelExtractionEvents.END_EXTRACTION.register(MaceIndicatorClient::update);
        // 2) linea 3D nel mondo
        LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN.register(MaceIndicatorClient::renderLine);
        // 3) testo sotto il mirino
        HudElementRegistry.attachElementBefore(
                VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath("maceindicator", "mace_hud"),
                (graphics, deltaTracker) -> extractHud(graphics));
    }

    // ------------------------------------------------------------------ calcolo

    private static void update(LevelExtractionContext ctx) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer me = mc.player;
        if (me == null || mc.level == null || !me.getMainHandItem().is(Items.MACE)) {
            info = null;
            return;
        }

        float pt = ctx.deltaTracker().getGameTimeDeltaPartialTick(false);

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
        boolean inRange = target != null && bestDist <= ATTACK_RANGE;   // colore: solo distanza
        boolean canSmash = inRange && fallOk;                           // testo "SMASH!"

        Vec3 from = null, to = null;
        if (target != null) {
            from = me.getPosition(pt).add(0, LINE_HEIGHT, 0);
            to = target.getPosition(pt).add(0, LINE_HEIGHT, 0);
        }
        info = new Info(from, to, target != null, bestDist, fall, fallOk, inRange, canSmash);
    }

    // ------------------------------------------------------------------ linea 3D

    private static void renderLine(LevelRenderContext context) {
        Info i = info;
        if (i == null || !i.hasTarget()) return;

        Vec3 cam = context.levelState().cameraRenderState.pos;
        Vec3 a = i.from().subtract(cam);   // coordinate relative alla camera (piu' precise)
        Vec3 b = i.to().subtract(cam);
        int color = i.inRange() ? GREEN : RED;

        PoseStack ps = context.poseStack();
        ps.pushPose();
        context.submitNodeCollector().submitCustomGeometry(ps, RenderTypes.debugFilledBox(),
                (pose, buffer) -> drawTube(pose, buffer, a, b, LINE_WIDTH, color));
        ps.popPose();
    }

    /**
     * Linea = tubo sottile a sezione quadrata tra a e b. Ogni faccia e' emessa in entrambi i
     * versi, cosi' si vede anche se il render type fa il culling delle facce.
     */
    private static void drawTube(PoseStack.Pose pose, VertexConsumer buf, Vec3 a, Vec3 b,
                                 float w, int color) {
        Vec3 dir = b.subtract(a);
        double len = dir.length();
        if (len < 1.0E-4) return;
        dir = dir.scale(1.0 / len);

        Vec3 ref = Math.abs(dir.y) > 0.99 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 right = dir.cross(ref).normalize().scale(w);
        Vec3 up = dir.cross(right).normalize().scale(w);

        Vec3[] off = {
                right.add(up), right.scale(-1).add(up),
                right.scale(-1).subtract(up), right.subtract(up)
        };

        for (int k = 0; k < 4; k++) {
            Vec3 a0 = a.add(off[k]), a1 = a.add(off[(k + 1) % 4]);
            Vec3 b0 = b.add(off[k]), b1 = b.add(off[(k + 1) % 4]);
            quad(pose, buf, a0, a1, b1, b0, color);
            quad(pose, buf, b0, b1, a1, a0, color);
        }
    }

    private static void quad(PoseStack.Pose pose, VertexConsumer buf,
                             Vec3 p1, Vec3 p2, Vec3 p3, Vec3 p4, int color) {
        buf.addVertex(pose, (float) p1.x, (float) p1.y, (float) p1.z).setColor(color);
        buf.addVertex(pose, (float) p2.x, (float) p2.y, (float) p2.z).setColor(color);
        buf.addVertex(pose, (float) p3.x, (float) p3.y, (float) p3.z).setColor(color);
        buf.addVertex(pose, (float) p4.x, (float) p4.y, (float) p4.z).setColor(color);
    }

    // ------------------------------------------------------------------ testo HUD

    private static void extractHud(GuiGraphicsExtractor g) {
        Info i = info;
        if (i == null) return;
        Minecraft mc = Minecraft.getInstance();

        int cx = mc.getWindow().getGuiScaledWidth() / 2;
        int cy = mc.getWindow().getGuiScaledHeight() / 2;
        int color = i.inRange() ? TEXT_GREEN : TEXT_RED;

        String distText = i.hasTarget() ? String.format("%.1f blocchi", i.dist()) : "Nessun player";
        centered(g, mc, distText, cx, cy + 20, color);
        centered(g, mc, String.format("Caduta: %.1f", i.fall()), cx, cy + 32,
                i.fallOk() ? TEXT_GREEN : TEXT_RED);
        if (i.canSmash()) centered(g, mc, "SMASH!", cx, cy + 44, TEXT_GREEN);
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
}
