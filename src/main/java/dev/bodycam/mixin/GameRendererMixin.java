package dev.bodycam.mixin;

import dev.bodycam.camera.BodycamEffects;
import dev.bodycam.camera.ChestCam;
import dev.bodycam.camera.PostEffects;
import dev.bodycam.config.BodycamConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
public class GameRendererMixin {

    @Shadow
    private void bobView(PoseStack poseStack, float partialTick) {
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void bodycam$onRenderLevel(float partialTick, long startTime, PoseStack poseStack, CallbackInfo ci) {
        BodycamConfig config = BodycamConfig.loadCached();
        BodycamEffects.updateConfig(config);
        // Fresh-frame flag for CameraState.cameraUpdated: our Camera.setup TAIL
        // hook sets it true. Mods that cancel Camera.setup (Superb Warfare does
        // it for every vehicle/drone seat) leave it false, and everything that
        // consumes the motion state downstream must then fall back to vanilla
        // behaviour instead of reusing last frame's values.
        dev.bodycam.camera.CameraState.INSTANCE.cameraUpdated = false;
    }

    @Inject(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;setInverseViewRotationMatrix(Lorg/joml/Matrix3f;)V",
            shift = At.Shift.AFTER))
    private void bodycam$applyRoll(float partialTick, long startTime, PoseStack poseStack, CallbackInfo ci) {
        if (!BodycamEffects.getConfig().enabled) return;
        // No camera hook this frame (vehicle seat cancelled Camera.setup) -> the
        // roll state is stale: skip, the vehicle view renders untransformed.
        if (!dev.bodycam.camera.CameraState.INSTANCE.cameraUpdated) return;
        if (!BodycamEffects.hookRollLogado) {
            BodycamEffects.hookRollLogado = true;
            dev.bodycam.BodycamClient.LOGGER.info("[bodycam] hook de ROLL em renderLevel ATIVO");
        }
        float roll = (float) BodycamEffects.getRollTotal();
        if (Math.abs(roll) < 0.05f) return;
        poseStack.mulPose(new Quaternionf().rotationZ((float) Math.toRadians(roll)));
    }

    @Redirect(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;bobView(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"))
    private void bodycam$vanillaBob(GameRenderer self, PoseStack poseStack, float partialTick) {
        BodycamConfig cfg = BodycamEffects.getConfig();
        if (cfg.enabled && cfg.disableVanillaBobbing) return;
        this.bobView(poseStack, partialTick);
    }

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void bodycam$wideFov(Camera camera, float partialTick, boolean changingFov, CallbackInfoReturnable<Double> cir) {
        // Bodycam FOV suspended while riding a vehicle: Superb Warfare drives
        // its own vehicle/turret view, the x1.15 chest wide-angle must not
        // stack on it (getFov runs BEFORE Camera.setup, so gate on the vehicle
        // itself, not on cameraUpdated).
        net.minecraft.client.player.LocalPlayer player = net.minecraft.client.Minecraft.getInstance().player;
        if (player != null && player.getVehicle() != null) return;
        double mult = ChestCam.getFovMultiplier();
        if (mult != 1.0) {
            cir.setReturnValue(cir.getReturnValue() * mult);
        }
    }

    @Inject(method = "renderLevel", at = @At("TAIL"))
    private void bodycam$postFX(float partialTick, long startTime, PoseStack poseStack, CallbackInfo ci) {
        if (!PostEffects.isRegistered()) return;
        BodycamConfig cfg = BodycamEffects.getConfig();
        if (!cfg.enabled || !cfg.postFXEnabled) return;
        // Camera hook skipped this frame (vehicle seat) -> motion state stale:
        // no bodycam post-FX over the vehicle's own view (was the blur glitch).
        if (!dev.bodycam.camera.CameraState.INSTANCE.cameraUpdated) return;
        if (dev.bodycam.compat.IrisCompat.isRenderingShadowPass()) return;

        PostEffects.render();
    }
}
