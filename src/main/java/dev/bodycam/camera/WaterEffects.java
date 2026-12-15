package dev.bodycam.camera;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.bodycam.BodycamClient;
import dev.bodycam.config.BodycamConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

public class WaterEffects {
    private static final CameraState state = CameraState.INSTANCE;
    private static long lastNanos = 0;
    private static double waveTime = 0.0;
    private static boolean wasInWater = false;
    private static double waterEntryTime = 0.0;

    public static void update() {
        BodycamConfig cfg = BodycamEffects.getConfig();
        if (!cfg.enabled || !cfg.waterEnabled) return;

        long now = System.nanoTime();
        double dt = lastNanos == 0 ? 0.0 : (now - lastNanos) / 1.0e9;
        lastNanos = now;
        dt = Mth.clamp((float) dt, 0.0f, 0.1f);

        waveTime += dt * cfg.waveSpeed;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        boolean inWater = mc.player.isUnderWater() || mc.player.isInWater();
        if (inWater && !wasInWater) {
            waterEntryTime = now / 1.0e9;
        }
        wasInWater = inWater;
    }

    /**
     * Forge equivalent of Fabric's WorldRenderEvents.AFTER_ENTITIES: called
     * from the RenderLevelStageEvent listener in BodycamClient with the event
     * pose stack and the current camera position.
     */
    public static void render(PoseStack matrices, Vec3 camPos) {
        BodycamConfig cfg = BodycamEffects.getConfig();
        if (!cfg.enabled || !cfg.waterEnabled) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        boolean inWater = mc.player.isUnderWater() || mc.player.isInWater();
        if (!inWater) return;

        // Water VFX are world-space geometry: emit vertices through the world
        // view matrix (camera rotation * translate(-camera)) and the position_color
        // core shader. Terrain/entities are already in the depth buffer, so depth
        // test stays ON (blocks occlude the water) while depth writes stay OFF
        // (transparent pass drawn after entities).
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

        matrices.pushPose();
        matrices.translate(-camPos.x, -camPos.y, -camPos.z);
        Matrix4f mat = matrices.last().pose();

        renderCaustics(mat, cfg, camPos);
        renderWaterSurface(mat, cfg, camPos);

        matrices.popPose();

        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }

    private static void renderCaustics(Matrix4f mat, BodycamConfig cfg, Vec3 camPos) {
        if (cfg.causticsStrength <= 0.01) return;

        double time = waveTime;
        double strength = cfg.causticsStrength;

        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();

        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        int radius = 8;
        int px = (int) camPos.x;
        int pz = (int) camPos.z;
        int py = (int) camPos.y;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                float worldX = px + dx;
                float worldZ = pz + dz;

                double wave1 = Math.sin(worldX * 0.5 + time * 2.0) * Math.cos(worldZ * 0.5 + time * 1.5);
                double wave2 = Math.sin(worldX * 0.3 - time * 1.2) * Math.cos(worldZ * 0.7 + time * 0.8);
                double caustic = (wave1 + wave2) * 0.5;

                if (caustic > 0.3) {
                    float alpha = (float) ((caustic - 0.3) * strength * 0.3);
                    float r = 0.7f;
                    float g = 0.9f;
                    float b = 1.0f;

                    float y = py + 0.1f;
                    buffer.vertex(mat, worldX, y, worldZ).color(r, g, b, alpha).endVertex();
                    buffer.vertex(mat, worldX + 1f, y, worldZ).color(r, g, b, alpha).endVertex();
                    buffer.vertex(mat, worldX + 1f, y, worldZ + 1f).color(r, g, b, alpha).endVertex();
                    buffer.vertex(mat, worldX, y, worldZ + 1f).color(r, g, b, alpha).endVertex();
                }
            }
        }

        tesselator.end();
    }

    private static void renderWaterSurface(Matrix4f mat, BodycamConfig cfg, Vec3 camPos) {
        if (cfg.waterOpacity <= 0.01) return;

        double time = waveTime;
        double height = cfg.waveHeight;
        double freq = cfg.waveFrequency;

        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();

        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        int radius = 12;
        int px = (int) camPos.x;
        int pz = (int) camPos.z;
        int py = (int) camPos.y;

        float alpha = (float) cfg.waterOpacity;
        float r = (float) cfg.underwaterTintR;
        float g = (float) cfg.underwaterTintG;
        float b = (float) cfg.underwaterTintB;
        float foamK = (float) cfg.foamIntensity;

        for (int dx = -radius; dx < radius; dx++) {
            for (int dz = -radius; dz < radius; dz++) {
                float worldX = px + dx;
                float worldZ = pz + dz;

                double wave = Math.sin(worldX * freq + time) * Math.cos(worldZ * freq + time * 0.7) * height;
                float y = (float) (py + 0.5 + wave);

                float fr = r;
                float fg = g;
                float fb = b;
                float fa = alpha;

                if (foamK > 0.01f && height > 1.0e-4) {
                    // crest = how close to the wave peak (0..1); foam only on the crests
                    float crest = (float) ((wave / height) * 0.5 + 0.5);
                    float foam = foamK * (float) Math.max(0.0, (crest - 0.70) * 3.3);
                    foam = Math.min(foam, 1.0f);
                    fr = fr + (1.0f - fr) * foam;
                    fg = fg + (1.0f - fg) * foam;
                    fb = fb + (1.0f - fb) * foam;
                    fa = Math.min(1.0f, fa + foam * 0.35f);
                }

                buffer.vertex(mat, worldX, y, worldZ).color(fr, fg, fb, fa).endVertex();
                buffer.vertex(mat, worldX + 1f, y, worldZ).color(fr, fg, fb, fa).endVertex();
                buffer.vertex(mat, worldX + 1f, y, worldZ + 1f).color(fr, fg, fb, fa).endVertex();
                buffer.vertex(mat, worldX, y, worldZ + 1f).color(fr, fg, fb, fa).endVertex();
            }
        }

        tesselator.end();
    }

    public static boolean isInWater() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return false;
        return player.isUnderWater() || player.isInWater();
    }

    public static double getWaveTime() {
        return waveTime;
    }
}
