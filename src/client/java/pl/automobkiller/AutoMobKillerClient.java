package pl.automobkiller;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.Comparator;

/**
 * Client-side automation. The server still decides whether attacks/movement are accepted.
 * Direct movement is intentionally simple: this is not a full obstacle-avoiding pathfinder.
 */
public final class AutoMobKillerClient implements ClientModInitializer {
    private static final double SEARCH_RANGE = 16.0;
    private static final double ATTACK_RANGE = 3.0;
    private static final int EAT_AT_OR_BELOW = 6;

    private KeyMapping toggleKey;
    private boolean enabled;
    private boolean eating;
    private int tickCounter;
    private LivingEntity target;

    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.automobkiller.toggle", GLFW.GLFW_KEY_P, "category.automobkiller"));
        ClientTickEvents.END_CLIENT_TICK.register(client -> tick(client));
    }

    private void tick(Minecraft client) {
        while (toggleKey.consumeClick()) {
            enabled = !enabled;
            target = null;
            releaseControls(client);
            if (client.player != null) {
                client.player.displayClientMessage(Component.literal(
                        "AutoMobKiller: " + (enabled ? "WŁĄCZONY" : "WYŁĄCZONY")), true);
            }
        }

        if (!enabled || client.player == null || client.level == null || client.gameMode == null || client.screen != null) {
            if (!enabled) releaseControls(client);
            return;
        }

        var player = client.player;
        if (player.isDeadOrDying()) { releaseControls(client); return; }

        // Eat only food held in the main hand, using the normal use-item input.
        if (player.getFoodData().getFoodLevel() <= EAT_AT_OR_BELOW && player.getMainHandItem().isEdible()) {
            eating = true;
        }
        if (eating) {
            ItemStack held = player.getMainHandItem();
            if (!held.isEdible() || player.getFoodData().getFoodLevel() >= 20) {
                eating = false;
                client.options.keyUse.setDown(false);
            } else {
                stopMovement(client);
                client.options.keyUse.setDown(true);
                return;
            }
        }

        client.options.keyUse.setDown(false);
        if (target == null || !target.isAlive() || target.distanceTo(player) > SEARCH_RANGE + 4) {
            AABB area = player.getBoundingBox().inflate(SEARCH_RANGE);
            target = client.level.getEntitiesOfClass(Mob.class, area, mob -> mob.isAlive() && !mob.isAlliedTo(player))
                    .stream()
                    .min(Comparator.comparingDouble(player::distanceTo))
                    .orElse(null);
        }

        if (target == null) {
            stopMovement(client);
            return;
        }

        aimAt(player, target);
        double distance = player.distanceTo(target);
        if (distance > ATTACK_RANGE) {
            client.options.keyUp.setDown(true);
            client.options.keyDown.setDown(false);
            client.options.keyLeft.setDown(false);
            client.options.keyRight.setDown(false);
            client.options.keySprint.setDown(distance > 6.0);
        } else {
            stopMovement(client);
            if (++tickCounter >= 3 && player.getAttackStrengthScale(0.5F) >= 1.0F) {
                client.gameMode.attack(player, target);
                player.swing(InteractionHand.MAIN_HAND);
                tickCounter = 0;
            }
        }
    }

    private static void aimAt(LivingEntity player, LivingEntity target) {
        Vec3 delta = target.getEyePosition().subtract(player.getEyePosition());
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        float yaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, horizontal));
        player.setYRot(yaw);
        player.setXRot(pitch);
    }

    private static void stopMovement(Minecraft client) {
        client.options.keyUp.setDown(false);
        client.options.keyDown.setDown(false);
        client.options.keyLeft.setDown(false);
        client.options.keyRight.setDown(false);
        client.options.keySprint.setDown(false);
    }

    private void releaseControls(Minecraft client) {
        stopMovement(client);
        client.options.keyUse.setDown(false);
        eating = false;
    }
}
