
package pl.automobkiller;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyMappingHelper;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;

public final class AutoMobKillerClient implements ClientModInitializer {

    private static final double SEARCH_RANGE = 16.0;
    private static final double ATTACK_RANGE = 3.0;
    private static final int EAT_AT_OR_BELOW = 6;

    private static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(
                    Identifier.fromNamespaceAndPath(
                            "automobkiller",
                            "main"
                    )
            );

    private KeyMapping toggleKey;

    private boolean enabled = false;
    private boolean eating = false;

    private LivingEntity target = null;

    @Override
    public void onInitializeClient() {

        toggleKey = KeyMappingHelper.registerKeyMapping(
                new KeyMapping(
                        "key.automobkiller.toggle",
                        InputConstants.Type.KEYBOARD,
                        InputConstants.KEY_P,
                        CATEGORY
                )
        );

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {

        // KLAWISZ P - WLACZANIE I WYLACZANIE

        while (toggleKey.consumeClick()) {

            enabled = !enabled;
            target = null;

            releaseControls(client);

            if (client.player != null) {
                client.gui.hud.setOverlayMessage(
                        Component.literal(
                                "AutoMobKiller: " +
                                (enabled ? "WLACZONY" : "WYLACZONY")
                        ),
                        true
                );
            }
        }

        if (!enabled ||
                client.player == null ||
                client.level == null ||
                client.gameMode == null ||
                client.gui.screen() != null) {

            releaseControls(client);
            return;
        }

        var player = client.player;

        if (player.isDeadOrDying()) {
            releaseControls(client);
            return;
        }

        // AUTOMATYCZNE JEDZENIE

        ItemStack held = player.getMainHandItem();

        if (player.getFoodData().getFoodLevel() <= EAT_AT_OR_BELOW
                && held.has(DataComponents.CONSUMABLE)) {
            eating = true;
        }

        if (eating) {

            held = player.getMainHandItem();

            if (!held.has(DataComponents.CONSUMABLE)
                    || player.getFoodData().getFoodLevel() >= 20) {

                eating = false;
                client.options.keyUse.setDown(false);

            } else {

                stopMovement(client);

                client.options.keyAttack.setDown(false);
                client.options.keyUse.setDown(true);

                return;
            }
        }

        client.options.keyUse.setDown(false);

        // SZUKANIE MOBA

        if (target == null ||
                !target.isAlive() ||
                target.distanceTo(player) > SEARCH_RANGE + 4) {

            AABB area = player.getBoundingBox().inflate(SEARCH_RANGE);

            target = client.level.getEntitiesOfClass(
                    Mob.class,
                    area,
                    mob -> mob.isAlive() && !mob.isAlliedTo(player)
            ).stream()
                    .min(Comparator.comparingDouble(player::distanceTo))
                    .orElse(null);
        }

        if (target == null) {
            stopMovement(client);
            client.options.keyAttack.setDown(false);
            return;
        }

        // CELOWANIE W KLATKE PIERSIOWA

        aimAt(player, target);

        double distance = player.distanceTo(target);

        // CHODZENIE DO MOBA

        if (distance > ATTACK_RANGE) {

            client.options.keyAttack.setDown(false);

            client.options.keyUp.setDown(true);
            client.options.keyDown.setDown(false);

            client.options.keyLeft.setDown(false);
            client.options.keyRight.setDown(false);

            client.options.keySprint.setDown(distance > 6.0);

        } else {

            stopMovement(client);

            // PRZYTRZYMANIE LEWEGO PRZYCISKU MYSZY

            client.options.keyAttack.setDown(true);
        }
    }

    // CELOWANIE W KLATKE PIERSIOWA

    private static void aimAt(
            LivingEntity player,
            LivingEntity target
    ) {

        Vec3 chestPosition = target.position().add(
                0.0,
                target.getBbHeight() * 0.55,
                0.0
        );

        Vec3 delta = chestPosition.subtract(
                player.getEyePosition()
        );

        double horizontal = Math.sqrt(
                delta.x * delta.x + delta.z * delta.z
        );

        float yaw = (float) (
                Math.toDegrees(
                        Math.atan2(delta.z, delta.x)
                ) - 90.0
        );

        float pitch = (float) -Math.toDegrees(
                Math.atan2(delta.y, horizontal)
        );

        player.setYRot(yaw);
        player.setXRot(pitch);
    }

    // ZATRZYMANIE RUCHU

    private static void stopMovement(Minecraft client) {

        client.options.keyUp.setDown(false);
        client.options.keyDown.setDown(false);

        client.options.keyLeft.setDown(false);
        client.options.keyRight.setDown(false);

        client.options.keySprint.setDown(false);
    }

    // ZWOLNIENIE PRZYCISKOW

    private void releaseControls(Minecraft client) {

        stopMovement(client);

        client.options.keyUse.setDown(false);
        client.options.keyAttack.setDown(false);

        eating = false;
    }
}
