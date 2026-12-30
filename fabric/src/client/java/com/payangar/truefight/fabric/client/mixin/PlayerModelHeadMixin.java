package com.payangar.truefight.fabric.client.mixin;

import com.zigythebird.playeranim.accessors.IAvatarAnimationState;
import com.zigythebird.playeranim.animation.AvatarAnimManager;
import com.zigythebird.playeranimcore.bones.PlayerAnimBone;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * FIXME: fake (spike) - keeps the head looking where the player looks while an animation turns the
 * whole body: the head part gets the body bone's rotation taken back. Runs after Player Animation
 * Library's own setupAnim injection (priority 2001), which writes the animated pose.
 */
@Mixin(value = PlayerModel.class, priority = 3000)
abstract class PlayerModelHeadMixin {
    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V", at = @At("RETURN"))
    private void truefight$counterBodyRotationOnHead(AvatarRenderState state, CallbackInfo ci) {
        if (!(state instanceof IAvatarAnimationState animated)) {
            return;
        }
        AvatarAnimManager manager = animated.playerAnimLib$getAnimManager();
        if (manager == null || !manager.isActive()) {
            return;
        }
        PlayerAnimBone body = new PlayerAnimBone("body");
        manager.get3DTransform(body);
        if (body.rotation.lengthSquared() < 1.0E-8F) {
            return;
        }
        // In model space the body bone turns everything by rotationZYX(z, y, x), as a ModelPart does.
        ModelPart head = ((PlayerModel) (Object) this).getHead();
        Quaternionf local = new Quaternionf().rotationZYX(body.rotation.z, body.rotation.y, body.rotation.x).invert()
            .mul(new Quaternionf().rotationZYX(head.zRot, head.yRot, head.xRot));
        Vector3f angles = local.getEulerAnglesZYX(new Vector3f());
        head.xRot = angles.x;
        head.yRot = angles.y;
        head.zRot = angles.z;
    }
}
