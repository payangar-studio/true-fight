package com.payangar.truefight.fabric.client;

import com.payangar.truefight.CommonEntrypoint;
import com.payangar.truefight.client.ClientEntrypoint;
import com.payangar.truefight.vendor.network.FabricNetworkClient;
import com.zigythebird.playeranim.animation.PlayerAnimResources;
import com.zigythebird.playeranim.animation.PlayerAnimationController;
import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranim.api.PlayerAnimationFactory;
import com.zigythebird.playeranimcore.animation.Animation;
import com.zigythebird.playeranimcore.animation.keyframe.event.data.CustomInstructionKeyframeData;
import com.zigythebird.playeranimcore.animation.layered.modifier.AbstractFadeModifier;
import com.zigythebird.playeranimcore.animation.layered.modifier.SpeedModifier;
import com.zigythebird.playeranimcore.easing.EasingType;
import com.zigythebird.playeranimcore.enums.PlayState;
import java.util.Map;
import com.zigythebird.playeranimcore.loading.UniversalAnimLoader;
import com.zigythebird.playeranimcore.animation.ExtraAnimationData;
import java.util.HashMap;
import com.zigythebird.playeranimcore.molang.MolangLoader;
import com.zigythebird.playeranimcore.animation.HumanoidAnimationController;
import com.zigythebird.playeranimcore.animation.AnimationData;
import java.util.IdentityHashMap;
import org.joml.Quaternionf;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.SubmitNodeCollector;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.zigythebird.playeranimcore.api.firstPerson.FirstPersonMode;
import org.joml.Vector3f;
import org.joml.Matrix4f;
import net.minecraft.world.entity.Entity;
import java.util.Set;
import java.util.List;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.WeakHashMap;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.client.player.ClientPreAttackCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.Options;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Fabric's client entrypoint, named in the generated fabric.mod.json. */
public final class FabricClientEntrypoint implements ClientModInitializer {
    // FIXME: fake (spike) - plays the sword attack animation on every sword swing, stretched to the
    // attack cooldown, and moves the local player by the translation of the `body` bone (root motion).
    private static final Identifier LAYER = Identifier.fromNamespaceAndPath("truefight", "attack");
    private static final Identifier[] COMBO = {
        Identifier.fromNamespaceAndPath("truefight", "animation.sword.slash_1"),
        Identifier.fromNamespaceAndPath("truefight", "animation.sword.slash_2"),
        Identifier.fromNamespaceAndPath("truefight", "animation.sword.slash_3"),
    };
    /** The attack thrown while airborne: it loops from its "Air" marker until the player lands. */
    private static final Identifier AIR_ATTACK = Identifier.fromNamespaceAndPath("truefight", "animation.sword.pound_air");
    /** Ticks of the blend back to the pose underneath when an air attack lands. */
    private static final float LANDING_FADE_TICKS = 4f;
    /** An empty animation: blending into it fades the layer back to what lies underneath. */
    private static final Animation NOTHING = new Animation(new ExtraAnimationData(), LANDING_FADE_TICKS,
        Animation.LoopType.PLAY_ONCE, Map.of(), UniversalAnimLoader.NO_KEYFRAMES, new HashMap<>(), new HashMap<>());

    /** After the last attack of the combo, chaining goes back to this one: 1, 2, 3, 1, 2, 3... */
    private static final int COMBO_LOOP_FROM = 0;
    /** Ticks a click made before the recovery is kept, to fire as soon as the recovery is reached. */
    private static final int BUFFER_TICKS = 8;
    /** Ticks of the blend from the current pose into the next attack. */
    private static final int CHAIN_FADE_TICKS = 3;
    /** Ticks of the blend when the combo loops back from its last attack to its first. */
    private static final int LOOP_FADE_TICKS = 4;
    private static int bufferedClick;
    /** Attack cooldown of a sword (ticks): the animations play at their authored speed for it. */
    private static final float REFERENCE_COOLDOWN = 12.5f;
    /** Per player: next combo index. */
    private static final Map<Player, int[]> COMBO_STATE = new WeakHashMap<>();
    private static final Map<Player, LivingEntity.SwingDescription> LAST_SWING = new WeakHashMap<>();
    /** The local player's running attack for root motion: its animation, speed and start, else null. */
    private static Animation rootAnimation;
    private static float rootSpeed;
    private static Vec3 rootStart;
    private static float rootStartZ;
    /** Forward translation of `body` (pixels, model -Z) sampled every SAMPLE_STEP animation ticks. */
    private static final Map<Animation, float[]> BODY_Z = new IdentityHashMap<>();
    private static final float SAMPLE_STEP = 0.25f;
    /** Whether the local player's running attack has dealt its hit already. */
    private static boolean landed = true;

    @Override
    public void onInitializeClient() {
        FabricNetworkClient.register(CommonEntrypoint.NETWORK);
        ClientEntrypoint.init();

        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LAYER, 2000, avatar -> {
            PlayerAnimationController layer = new PlayerAnimationController(avatar, (controller, state, setter) -> PlayState.STOP);
            // The forward translation of the body moves the entity instead: hide it so the model does not
            // move twice. Vertical and sideways translations stay on the model.
            layer.setPostAnimationSetupConsumer(bones -> bones.apply("body").positionZEnabled = false);
            layer.setFirstPersonMode(FirstPersonMode.THIRD_PERSON_MODEL);
            return layer;
        });

        // With a sword, a click never hits right away: it starts an attack, whose hit lands at its contact.
        ClientPreAttackCallback.EVENT.register((client, player, clickCount) -> {
            if (!player.getMainHandItem().is(ItemTags.SWORDS)) {
                return false;
            }
            if (clickCount > 0) {
                if (beforeRecovery(player)) {
                    bufferedClick = BUFFER_TICKS;
                } else {
                    startAttack(client, player);
                }
            }
            return true;
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null) {
                return;
            }
            // Other players: their attack shows when the server relays their swing (late by the contact time).
            for (Player player : client.level.players()) {
                landAirAttack(player);
                LivingEntity.SwingDescription swing = player.getCurrentSwing();
                LivingEntity.SwingDescription last = LAST_SWING.put(player, swing);
                if (player != client.player && swing != null && swing != last && swing.hand() == InteractionHand.MAIN_HAND
                    && player.getMainHandItem().is(ItemTags.SWORDS)) {
                    startAttack(client, player);
                }
            }
            LocalPlayer player = client.player;
            if (player == null) {
                return;
            }
            applyRootMotion(player);
            // FIXME: fake (spike) - debug trace of every attack tick.
            if (PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER) instanceof PlayerAnimationController dbg && dbg.isActive()
                && dbg.getCurrentAnimationInstance() != null) {
                org.slf4j.LoggerFactory.getLogger("truefight-spike").info(String.format(java.util.Locale.ROOT,
                    "TFDBG t=%d anim=%s at=%.2f bodyZ=%.2f pos=(%.3f, %.3f) vel=(%.3f, %.3f) buffered=%d",
                    client.level.getGameTime(), PlayerAnimResources.getAnimations().entrySet().stream()
                        .filter(e -> e.getValue() == dbg.getCurrentAnimationInstance()).map(e -> e.getKey().getPath()).findFirst().orElse("?"),
                    dbg.getAnimationTicks(), dbg.getBone("body").position.z, player.getX(), player.getZ(),
                    player.getDeltaMovement().x, player.getDeltaMovement().z, bufferedClick));
            }
            if (bufferedClick > 0) {
                bufferedClick--;
                if (!beforeRecovery(player)) {
                    bufferedClick = 0;
                    startAttack(client, player);
                }
            }
            sweepBlade(client, player);
            // The keyboard input is replaced on login and respawn: wrap it again whenever needed.
            if (!(player.input instanceof FreezableInput)) {
                player.input = new FreezableInput(client.options);
            }
            FreezableInput.frozen = PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER)
                instanceof PlayerAnimationController layer && layer.isActive();
        });
    }

    /** Whether the local player runs an attack: no walking or jumping meanwhile. */
    public static boolean isAttacking() {
        return FreezableInput.frozen;
    }

    /** How far the camera may turn away from a locked body, as vanilla limits the head (degrees). */
    public static final float MAX_HEAD_TURN = 50f;
    private static float lockedBodyYaw = Float.NaN;

    /**
     * The yaw the local player's body is locked to during a whole attack, else NaN. Each attack, chained
     * ones included, locks the yaw the player faces when it starts.
     */
    public static float bodyLockYaw() {
        LocalPlayer player = Minecraft.getInstance().player;
        boolean locked = player != null && isAttacking();
        if (!locked) {
            lockedBodyYaw = Float.NaN;
        } else if (Float.isNaN(lockedBodyYaw)) {
            lockedBodyYaw = player.getYRot();
        }
        return lockedBodyYaw;
    }

    /** Plays the next attack of the combo on a player, chained if the previous one still plays. */
    private static void startAttack(Minecraft client, Player player) {
        if (player == client.player) {
            org.slf4j.LoggerFactory.getLogger("truefight-spike").info("TFDBG start attack, chained="
                + (PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER) instanceof PlayerAnimationController l && l.isActive()));
        }
        if (!(PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER) instanceof PlayerAnimationController layer)) {
            return;
        }
        int[] combo = COMBO_STATE.computeIfAbsent(player, p -> new int[] {0});
        if (!player.onGround() && !player.isInWater() && !player.getAbilities().flying) {
            startAirAttack(client, player, layer);
            combo[0] = 0;
            return;
        }
        // The combo only continues when the click lands while the previous attack still plays.
        if (!layer.isActive()) {
            combo[0] = 0;
        }
        // Looping back from the last attack to an earlier one: its first pose does not follow the last
        // attack's end, so that chain blends.
        boolean loopsBack = layer.isActive() && combo[0] == COMBO_LOOP_FROM && COMBO_LOOP_FROM < COMBO.length - 1;
        Animation animation = PlayerAnimResources.getAnimation(COMBO[combo[0]]);
        combo[0] = combo[0] + 1 < COMBO.length ? combo[0] + 1 : COMBO_LOOP_FROM;
        // The authored duration is the sword's; a slower or faster weapon scales it.
        float speed = REFERENCE_COOLDOWN / player.getCurrentItemAttackStrengthDelay();
        layer.removeAllModifiers();
        layer.addModifierLast(new SpeedModifier(speed));
        Animation previous = layer.isActive() ? layer.getCurrentAnimationInstance() : null;
        if (previous != null && loopsBack) {
            layer.replaceAnimationWithFade(
                AbstractFadeModifier.standardFadeIn(LOOP_FADE_TICKS, EasingType.EASE_IN_OUT_SINE), animation);
        } else if (previous != null && layer.getAnimationTicks() > previous.data().<Float>get("endTick").orElse(previous.length()) + 1f) {
            // (A click kept for the end of the clip fires within a tick of it: still a plain chain.)
            // Chained while the previous attack was already fading back to idle: blend from that pose.
            layer.replaceAnimationWithFade(
                AbstractFadeModifier.standardFadeIn(CHAIN_FADE_TICKS, EasingType.EASE_IN_OUT_SINE), animation);
        } else {
            // Chained during the attack itself: no blend, the animations are authored to follow each other.
            layer.triggerAnimation(animation);
        }
        if (player == client.player) {
            HIT.clear();
            lockedBodyYaw = Float.NaN;
            // Swing right away so the other players see the attack start (they detect it from the swing).
            player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
            ((LocalPlayer) player).connection.send(ServerboundPunchPacket.INSTANCE);
            // The step is measured from where `body` starts in this animation, which may continue the previous one.
            rootAnimation = animation;
            rootSpeed = speed;
            rootStart = player.position();
            rootStartZ = bodyZAt(animation, 0f);
            landed = false;
        }
    }

    /** The blade's box in the item model (item units, after centering): center, then half sizes. */
    private static final Vector3f BLADE_CENTER = new Vector3f(10f / 16 - 0.5f, 10f / 16 - 0.5f, 0f);
    private static final float BLADE_HALF_LENGTH = 11f / 16 * Mth.SQRT_OF_TWO / 2;
    private static final float BLADE_HALF_WIDTH = 0.12f;
    /** A blade box drawn in a frame: its camera-relative transform, the camera, the animation time. */
    private record BladeFrame(Matrix4f box, Vec3 camera, float time) {
        Vec3 point(float x, float y, float z) {
            Vector3f p = box.transformPosition(new Vector3f(x, y, z));
            return camera.add(p.x, p.y, p.z);
        }
    }
    /** Blade boxes drawn since the last tick, oldest first; the last one carries over. */
    private static final List<BladeFrame> BLADE = new ArrayList<>();
    /** Entities the running attack has hit already: one hit per entity and attack. */
    private static final Set<Entity> HIT = new HashSet<>();

    /**
     * Called each frame the local player's main hand item is drawn, with the pose stack before the
     * item transform: records the blade's box and, with the hitboxes shown (F3 + B), draws it.
     */
    public static void onBladeDrawn(PoseStack poseStack, SubmitNodeCollector collector, Vec3 camera) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !client.player.getMainHandItem().is(ItemTags.SWORDS)) {
            return;
        }
        poseStack.pushPose();
        // The vanilla handheld item transform (thirdperson_righthand), the item model's centering, then
        // the blade's own frame: X along the blade, which is the item texture's diagonal.
        poseStack.translate(0f, 4f / 16, 0.5f / 16);
        poseStack.rotate(new Quaternionf().rotationXYZ(0f, -90f * Mth.DEG_TO_RAD, 55f * Mth.DEG_TO_RAD));
        poseStack.scale(0.85f, 0.85f, 0.85f);
        poseStack.translate(-0.5f, -0.5f, -0.5f);
        poseStack.translate(BLADE_CENTER.x + 0.5f, BLADE_CENTER.y + 0.5f, 0.5f);
        poseStack.rotate(new Quaternionf().rotationZ(45f * Mth.DEG_TO_RAD));

        float time = PlayerAnimationAccess.getPlayerAnimationLayer(client.player, LAYER)
            instanceof PlayerAnimationController layer ? layer.getAnimationTicks() : 0f;
        BladeFrame frame = new BladeFrame(new Matrix4f(poseStack.last().pose()), camera, time);
        if (isAttacking()) {
            BLADE.add(frame);
        } else {
            BLADE.clear();
        }
        if (client.debugEntries.isCurrentlyEnabled(DebugScreenEntries.ENTITY_HITBOXES)) {
            int color = isAttacking() && inHitWindow(client.player, time) ? 0xFFFF0000 : 0xFFFFFFFF;
            float width = client.gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth;
            collector.submitCustomGeometry(poseStack, RenderTypes.lines(), (pose, buffer) ->
                lineBox(pose, buffer, BLADE_HALF_LENGTH, BLADE_HALF_WIDTH, color, width));
        }
        poseStack.popPose();
    }

    /** The 12 edges of a box centered on the origin. */
    private static void lineBox(PoseStack.Pose pose, VertexConsumer buffer, float hx, float hy, int color, float width) {
        float[][] corners = new float[8][];
        for (int i = 0; i < 8; i++) {
            corners[i] = new float[] {(i & 1) == 0 ? -hx : hx, (i & 2) == 0 ? -hy : hy, (i & 4) == 0 ? -hy : hy};
        }
        int[][] edges = {{0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3}, {4, 6}, {5, 7}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        for (int[] edge : edges) {
            float[] a = corners[edge[0]];
            float[] b = corners[edge[1]];
            float nx = b[0] - a[0], ny = b[1] - a[1], nz = b[2] - a[2];
            float length = Mth.sqrt(nx * nx + ny * ny + nz * nz);
            buffer.addVertex(pose, a[0], a[1], a[2]).setColor(color).setNormal(pose, nx / length, ny / length, nz / length).setLineWidth(width);
            buffer.addVertex(pose, b[0], b[1], b[2]).setColor(color).setNormal(pose, nx / length, ny / length, nz / length).setLineWidth(width);
        }
    }

    /** Whether the player's running attack is, at that animation time, inside its damage window. */
    private static boolean inHitWindow(Player player, float time) {
        if (!(PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER) instanceof PlayerAnimationController layer)
            || layer.getCurrentAnimationInstance() == null) {
            return false;
        }
        Animation animation = layer.getCurrentAnimationInstance();
        if (animation == NOTHING) {
            return false;
        }
        return time >= animation.data().<Float>get("hitStartTick").orElse(0f)
            && time <= animation.data().<Float>get("hitEndTick").orElse(recoveryTick(animation));
    }

    /** Hits every living entity the blade's box went through since the last tick, inside the damage window. */
    private static void sweepBlade(Minecraft client, LocalPlayer player) {
        if (BLADE.isEmpty() || client.gameMode == null || !isAttacking()) {
            return;
        }
        List<Entity> candidates = client.level.getEntities(player, player.getBoundingBox().inflate(5),
            e -> e instanceof LivingEntity && e.isAlive() && !HIT.contains(e));
        for (int i = 0; i < BLADE.size(); i++) {
            BladeFrame to = BLADE.get(i);
            BladeFrame from = i == 0 ? to : BLADE.get(i - 1);
            if (!inHitWindow(player, to.time())) {
                continue;
            }
            // Sample the volume the box swept between the two frames.
            for (int step = 0; step <= 3; step++) {
                float t = step / 3f;
                for (int k = 0; k <= 8; k++) {
                    float x = -BLADE_HALF_LENGTH + 2 * BLADE_HALF_LENGTH * k / 8;
                    for (float y : new float[] {-BLADE_HALF_WIDTH, 0f, BLADE_HALF_WIDTH}) {
                        for (float z : new float[] {-BLADE_HALF_WIDTH, 0f, BLADE_HALF_WIDTH}) {
                            Vec3 point = from.point(x, y, z).lerp(to.point(x, y, z), t);
                            for (Entity entity : candidates) {
                                if (!HIT.contains(entity) && entity.getBoundingBox().contains(point)) {
                                    HIT.add(entity);
                                    client.gameMode.attack(player, entity);
                                }
                            }
                        }
                    }
                }
            }
        }
        BladeFrame last = BLADE.get(BLADE.size() - 1);
        BLADE.clear();
        BLADE.add(last);
    }

    /** Throws the air attack: no forward step, it holds its loop until the player lands. */
    private static void startAirAttack(Minecraft client, Player player, PlayerAnimationController layer) {
        Animation animation = PlayerAnimResources.getAnimation(AIR_ATTACK);
        layer.removeAllModifiers();
        layer.addModifierLast(new SpeedModifier(REFERENCE_COOLDOWN / player.getCurrentItemAttackStrengthDelay()));
        if (layer.isActive()) {
            layer.replaceAnimationWithFade(
                AbstractFadeModifier.standardFadeIn(CHAIN_FADE_TICKS, EasingType.EASE_IN_OUT_SINE), animation);
        } else {
            layer.triggerAnimation(animation);
        }
        if (player == client.player) {
            HIT.clear();
            lockedBodyYaw = Float.NaN;
            rootAnimation = null;
            player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
            ((LocalPlayer) player).connection.send(ServerboundPunchPacket.INSTANCE);
        }
    }

    /** Ends a running air attack once its player is back on the ground (no landing animation yet). */
    private static void landAirAttack(Player player) {
        if (player.onGround() && PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER) instanceof PlayerAnimationController layer
            && layer.isActive() && layer.getCurrentAnimationInstance() == PlayerAnimResources.getAnimation(AIR_ATTACK)) {
            layer.removeAllModifiers();
            layer.replaceAnimationWithFade(
                AbstractFadeModifier.standardFadeIn((int) LANDING_FADE_TICKS, EasingType.EASE_IN_OUT_SINE), NOTHING);
        }
    }

    /** Deals the hit of the local player's attack on what the crosshair points at now. */
    private static void land(Minecraft client, LocalPlayer player) {
        if (client.gameMode == null) {
            return;
        }
        if (client.hitResult instanceof EntityHitResult hit) {
            client.gameMode.attack(player, hit.getEntity());
        } else {
            player.resetAttackStrengthTicker();
        }
        // As vanilla's attack does: swing locally, and tell the server so the others see the swing.
        player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
        player.connection.send(ServerboundPunchPacket.INSTANCE);
    }

    /** The animation tick at which the hit lands: the "contact" instruction keyframe, else the recovery. */
    private static float contactTick(Animation animation) {
        for (CustomInstructionKeyframeData keyframe : animation.keyFrames().customInstructions()) {
            if (keyframe.getInstructions().contains("contact")) {
                return keyframe.getStartTick();
            }
        }
        return recoveryTick(animation);
    }

    /** The animation tick from which the attack can be chained: its last keyframe. */
    private static float recoveryTick(Animation animation) {
        return animation.data().<Float>get("recoveryTick").orElse(animation.length());
    }

    /** Whether the player runs an attack that has not reached its recovery yet. */
    private static boolean beforeRecovery(Player player) {
        return PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER) instanceof PlayerAnimationController layer
            && layer.isActive() && layer.getCurrentAnimationInstance() != null
            && layer.getAnimationTicks() < recoveryTick(layer.getCurrentAnimationInstance());
    }

    /**
     * Moves the local player so that it is where the animation's `body` will be. The entity is drawn
     * between its last two tick positions while the animation is drawn at its latest tick plus the
     * partial tick, so the entity must be one tick ahead: at the end of tick N (animation time T), the
     * velocity set here carries it, during tick N + 1, to the body position of time T + 2 ticks.
     */
    private static void applyRootMotion(LocalPlayer player) {
        if (rootAnimation == null) {
            return;
        }
        if (!(PlayerAnimationAccess.getPlayerAnimationLayer(player, LAYER) instanceof PlayerAnimationController layer)
            || !layer.isActive() || layer.getCurrentAnimationInstance() != rootAnimation) {
            rootAnimation = null;
            Vec3 velocity = player.getDeltaMovement();
            player.setDeltaMovement(0, velocity.y, 0);
            return;
        }
        float bodyYaw = Float.isNaN(bodyLockYaw()) ? player.getYRot() : bodyLockYaw();
        player.setYBodyRot(bodyYaw);
        float yaw = bodyYaw * Mth.DEG_TO_RAD;
        float forward = (rootStartZ - bodyZAt(rootAnimation, layer.getAnimationTicks() + 2 * rootSpeed)) / 16f;
        Vec3 target = rootStart.add(-Mth.sin(yaw) * forward, 0, Mth.cos(yaw) * forward);
        Vec3 velocity = player.getDeltaMovement();
        player.setDeltaMovement(target.x - player.getX(), velocity.y, target.z - player.getZ());
    }

    /** The raw forward translation of `body` at an animation time, from Player Animation Library's own curves. */
    private static float bodyZAt(Animation animation, float time) {
        float[] samples = BODY_Z.computeIfAbsent(animation, FabricClientEntrypoint::sampleBodyZ);
        float index = Mth.clamp(time / SAMPLE_STEP, 0f, samples.length - 1);
        int i0 = (int) index;
        int i1 = Math.min(i0 + 1, samples.length - 1);
        return Mth.lerp(index - i0, samples[i0], samples[i1]);
    }

    /** Evaluates the `body` curve with a throwaway controller, so keyframe easings match the game's. */
    private static float[] sampleBodyZ(Animation animation) {
        HumanoidAnimationController sampler = new HumanoidAnimationController(
            (controller, state, setter) -> PlayState.STOP, MolangLoader::createNewEngine);
        int count = (int) Math.ceil(animation.length() / SAMPLE_STEP) + 1;
        float[] samples = new float[count];
        for (int i = 0; i < count; i++) {
            sampler.triggerAnimation(animation, Math.min(i * SAMPLE_STEP, animation.length() - 0.01f));
            sampler.setupAnim(new AnimationData(0f, 0f, false));
            samples[i] = sampler.getBone("body").position.z;
        }
        org.slf4j.LoggerFactory.getLogger("truefight-spike").info("TFDBG body z samples: " + java.util.Arrays.toString(samples));
        return samples;
    }

    /** The keyboard input, emptied while an attack runs: no walking, no jump, no sprint. */
    private static final class FreezableInput extends KeyboardInput {
        static boolean frozen;

        FreezableInput(Options options) {
            super(options);
        }

        @Override
        public void tick() {
            super.tick();
            if (frozen) {
                // Keep sneaking as is, so the player does not stand up mid-attack.
                keyPresses = new Input(false, false, false, false, false, keyPresses.shift(), false);
                moveVector = Vec2.ZERO;
            }
        }

        @Override
        public void makeJump() {
            if (!frozen) {
                super.makeJump();
            }
        }
    }
}
