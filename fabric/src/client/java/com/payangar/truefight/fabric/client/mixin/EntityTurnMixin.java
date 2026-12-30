package com.payangar.truefight.fabric.client.mixin;

import com.payangar.truefight.fabric.client.FabricClientEntrypoint;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * FIXME: fake (spike) - while the local player's body is locked by an attack, keeps the camera within
 * the head's reach of the body, as vanilla limits the head. Entity.turn is only called by the mouse
 * handler, and neither vanilla nor Fabric API offers a way to bound it.
 */
@Mixin(Entity.class)
abstract class EntityTurnMixin {
    @Shadow
    public abstract float getYRot();

    @Shadow
    public abstract void setYRot(float yRot);

    @Shadow
    public float yRotO;

    @Inject(method = "turn", at = @At("TAIL"))
    private void truefight$keepCameraNearLockedBody(double xo, double yo, CallbackInfo ci) {
        if ((Object) this != Minecraft.getInstance().player) {
            return;
        }
        float body = FabricClientEntrypoint.bodyLockYaw();
        if (Float.isNaN(body)) {
            return;
        }
        float max = FabricClientEntrypoint.MAX_HEAD_TURN;
        setYRot(body + Mth.clamp(Mth.wrapDegrees(getYRot() - body), -max, max));
        yRotO = body + Mth.clamp(Mth.wrapDegrees(yRotO - body), -max, max);
    }
}
