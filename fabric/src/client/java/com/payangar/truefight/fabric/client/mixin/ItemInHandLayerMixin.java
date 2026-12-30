package com.payangar.truefight.fabric.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.payangar.truefight.fabric.client.FabricClientEntrypoint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** FIXME: fake (spike) - records where the local player's main hand item is drawn, for the blade hitbox. */
@Mixin(ItemInHandLayer.class)
abstract class ItemInHandLayerMixin {
    @Inject(
        method = "submitArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V",
            shift = At.Shift.AFTER))
    private void truefight$captureBlade(ArmedEntityRenderState state, ItemStackRenderState item, ItemStack itemStack,
                                        HumanoidArm arm, PoseStack poseStack, SubmitNodeCollector collector, int light,
                                        CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (arm == HumanoidArm.RIGHT && state instanceof AvatarRenderState avatar && client.player != null
            && avatar.id == client.player.getId()) {
            FabricClientEntrypoint.onBladeDrawn(poseStack, collector, client.gameRenderer.mainCamera().position());
        }
    }
}
