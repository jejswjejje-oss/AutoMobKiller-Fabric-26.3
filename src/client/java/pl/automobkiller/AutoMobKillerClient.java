package pl.automobkiller;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.*;

public final class AutoMobKillerClient implements ClientModInitializer {

    private static final double SEARCH_RANGE = 16.0;
    private static final double ATTACK_RANGE = 2.9;
    private static final int EAT_AT_OR_BELOW = 14;
    private static final int MAX_NODES = 3000;

    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("automobkiller", "main"));

    private KeyMapping toggleKey;
    private boolean enabled;
    private boolean eating;
    private Mob target;
    private List<BlockPos> path = new ArrayList<>();
    private int pathIndex;
    private int repathTimer;
    private int failedPaths;
    private int ticks;
    private final Map<Integer, Integer> ignored = new HashMap<>();

    private record Node(BlockPos pos, int cost, double score) {}

    @Override
    public void onInitializeClient() {
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.automobkiller.toggle",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_P,
                CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {
        ticks++;

        while (toggleKey.consumeClick()) {
            enabled = !enabled;
            reset();
            releaseControls(client);
            message(client, "AutoMobKiller: " + (enabled ? "WLACZONY" : "WYLACZONY"));
        }

        // Gdy bot jest wylaczony, nie dotykamy klawiszy gracza
        if (!enabled) {
            return;
        }

        LocalPlayer player = client.player;

        if (player == null || client.level == null || client.gameMode == null
                || player.isDeadOrDying()) {
            enabled = false;
            reset();
            releaseControls(client);
            return;
        }

        if (client.gui.screen() != null) {
            releaseControls(client);
            return;
        }

        if (handleEating(client, player)) {
            return;
        }

        Level level = client.level;

        if (target == null || !target.isAlive() || target.distanceTo(player) > SEARCH_RANGE + 4) {
            target = findTarget(level, player);
            path.clear();
            repathTimer = 0;
            failedPaths = 0;
        }

        if (target == null) {
            releaseControls(client);
            return;
        }

        boolean inReach = target.getBoundingBox()
                .distanceToSqr(player.getEyePosition()) <= ATTACK_RANGE * ATTACK_RANGE;

        if (inReach && player.hasLineOfSight(target)) {
            failedPaths = 0;
            repathTimer = 0;
            path.clear();
            fight(client, player);
        } else {
            walk(client, player, level);
        }
    }

    private Mob findTarget(Level level, LocalPlayer player) {
        ignored.values().removeIf(until -> until <= ticks);

        return level.getEntitiesOfClass(
                        Mob.class,
                        player.getBoundingBox().inflate(SEARCH_RANGE),
                        mob -> mob.isAlive()
                                && mob instanceof Enemy
                                && !mob.isAlliedTo(player)
                                && !ignored.containsKey(mob.getId()))
                .stream()
                .min(Comparator.comparingDouble(player::distanceTo))
                .orElse(null);
    }

    // JEDZENIE Z HOTBARU

    private boolean handleEating(Minecraft client, LocalPlayer player) {
        int food = player.getFoodData().getFoodLevel();

        if (eating && (food >= 18 || !isFood(player.getMainHandItem()))) {
            eating = false;
            client.options.keyUse.setDown(false);
        }

        if (!eating && food <= EAT_AT_OR_BELOW) {
            for (int slot = 0; slot < 9; slot++) {
                if (isFood(player.getInventory().getItem(slot))) {
                    player.getInventory().setSelectedSlot(slot);
                    eating = true;
                    break;
                }
            }
        }

        if (eating) {
            stopMovement(client);
            client.options.keyJump.setDown(false);
            client.options.keyUse.setDown(true);
        }

        return eating;
    }

    private static boolean isFood(ItemStack stack) {
        return stack.has(DataComponents.FOOD)
                && !stack.is(Items.ROTTEN_FLESH)
                && !stack.is(Items.SPIDER_EYE)
                && !stack.is(Items.PUFFERFISH)
                && !stack.is(Items.CHORUS_FRUIT)
                && !stack.is(Items.POISONOUS_POTATO);
    }

    // WALKA Z CRITAMI

    private void fight(Minecraft client, LocalPlayer player) {
        selectWeapon(player);
        stopMovement(client);
        player.setSprinting(false);
        aimAt(player, target.position().add(0.0, target.getBbHeight() * 0.55, 0.0));

        client.options.keyJump.setDown(false);

        if (player.getAttackStrengthScale(0.5F) < 0.95F) {
            return;
        }

        boolean canJump = !player.isInWater() && !player.onClimbable()
                && passable(client.level, player.blockPosition().above(2));

        if (canJump && player.onGround()) {
            client.options.keyJump.setDown(true);
            return;
        }

        // Crit: atak podczas spadania
        if (!canJump || player.getDeltaMovement().y < -0.08) {
            client.gameMode.attack(player, target);
            player.swing(InteractionHand.MAIN_HAND,
                    player.getMainHandItem().getAttackAnimation(), false);
        }
    }

    private static void selectWeapon(LocalPlayer player) {
        for (String type : new String[] {"_sword", "_axe"}) {
            for (int slot = 0; slot < 9; slot++) {
                String id = player.getInventory().getItem(slot).getItem().getDescriptionId();
                if (id.endsWith(type)) {
                    player.getInventory().setSelectedSlot(slot);
                    return;
                }
            }
        }
    }

    // CHODZENIE PO WYZNACZONEJ TRASIE

    private void walk(Minecraft client, LocalPlayer player, Level level) {
        boolean stable = player.onGround() || player.isInWater();

        if (--repathTimer <= 0 && stable) {
            List<BlockPos> found = findPath(level,
                    BlockPos.containing(player.getX(), player.getY() + 0.5, player.getZ()),
                    target.blockPosition());
            pathIndex = 0;
            repathTimer = 10;

            if (found == null) {
                path.clear();
                // Pomin moba dopiero po kilku nieudanych probach
                if (++failedPaths >= 6) {
                    ignored.put(target.getId(), ticks + 100);
                    target = null;
                    failedPaths = 0;
                }
            } else {
                path = found;
                failedPaths = 0;
            }
        }

        if (target == null || failedPaths > 0) {
            stopMovement(client);
            client.options.keyJump.setDown(false);
            return;
        }

        while (pathIndex < path.size()) {
            BlockPos next = path.get(pathIndex);
            double dx = next.getX() + 0.5 - player.getX();
            double dz = next.getZ() + 0.5 - player.getZ();

            if (dx * dx + dz * dz > 0.12 || Math.abs(next.getY() - player.getY()) > 1.0) {
                break;
            }
            pathIndex++;
        }

        // Koniec trasy: podejdz prosto do moba
        Vec3 destination = pathIndex < path.size()
                ? Vec3.atBottomCenterOf(path.get(pathIndex))
                : target.position();

        aimAt(player, new Vec3(destination.x, player.getEyeY(), destination.z));

        client.options.keyUp.setDown(true);
        client.options.keySprint.setDown(player.distanceTo(target) > 6.0);
        client.options.keyJump.setDown(
                player.isInWater() || destination.y > player.getY() + 0.5);
    }

    // A*

    private static List<BlockPos> findPath(Level level, BlockPos start, BlockPos goal) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Map<BlockPos, BlockPos> parents = new HashMap<>();
        Map<BlockPos, Integer> costs = new HashMap<>();

        open.add(new Node(start, 0, start.distManhattan(goal)));
        costs.put(start, 0);
        int visited = 0;

        while (!open.isEmpty() && visited++ < MAX_NODES) {
            Node node = open.poll();
            BlockPos current = node.pos();

            if (node.cost() > costs.get(current)) {
                continue;
            }

            if (current.distManhattan(goal) <= 2) {
                List<BlockPos> result = new ArrayList<>();
                for (BlockPos p = current; !p.equals(start); p = parents.get(p)) {
                    result.add(p);
                }
                Collections.reverse(result);
                return result;
            }

            for (Direction direction : Direction.Plane.HORIZONTAL) {
                BlockPos next = neighbor(level, current, direction);
                if (next == null) {
                    continue;
                }

                int cost = node.cost() + 1;
                if (cost < costs.getOrDefault(next, Integer.MAX_VALUE)) {
                    costs.put(next, cost);
                    parents.put(next, current);
                    open.add(new Node(next, cost, cost + next.distManhattan(goal)));
                }
            }
        }

        return null;
    }

    private static BlockPos neighbor(Level level, BlockPos from, Direction direction) {
        BlockPos side = from.relative(direction);

        if (standable(level, side)) {
            return side;
        }

        // Wejscie o jeden blok w gore
        if (passable(level, from.above(2)) && standable(level, side.above())) {
            return side.above();
        }

        // Zejscie maksymalnie o trzy bloki
        if (passable(level, side) && passable(level, side.above())) {
            for (int drop = 1; drop <= 3; drop++) {
                BlockPos lower = side.below(drop);
                if (standable(level, lower)) {
                    return lower;
                }
                if (!passable(level, lower)) {
                    break;
                }
            }
        }

        return null;
    }

    private static boolean standable(Level level, BlockPos pos) {
        if (!passable(level, pos) || !passable(level, pos.above())) {
            return false;
        }

        if (level.getBlockState(pos).is(Blocks.WATER)) {
            return true;
        }

        BlockState floor = level.getBlockState(pos.below());
        VoxelShape shape = floor.getCollisionShape(level, pos.below());

        // Ploty i murki maja wysokosc 1.5 bloku
        return !shape.isEmpty()
                && shape.max(Direction.Axis.Y) <= 1.0
                && !floor.is(Blocks.MAGMA_BLOCK)
                && !floor.is(Blocks.CACTUS);
    }

    private static boolean passable(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);

        return state.getCollisionShape(level, pos).isEmpty()
                && !state.is(Blocks.LAVA)
                && !state.is(Blocks.FIRE)
                && !state.is(Blocks.SOUL_FIRE);
    }

    private static void aimAt(LocalPlayer player, Vec3 point) {
        Vec3 delta = point.subtract(player.getEyePosition());
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);

        player.setYRot((float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0));
        player.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, horizontal)));
    }

    private static void message(Minecraft client, String text) {
        if (client.player != null) {
            client.gui.hud.setOverlayMessage(Component.literal(text), true);
        }
    }

    private void reset() {
        target = null;
        path.clear();
        ignored.clear();
        repathTimer = 0;
        failedPaths = 0;
        eating = false;
    }

    private static void stopMovement(Minecraft client) {
        client.options.keyUp.setDown(false);
        client.options.keySprint.setDown(false);
    }

    private void releaseControls(Minecraft client) {
        stopMovement(client);
        client.options.keyJump.setDown(false);
        client.options.keyUse.setDown(false);
        eating = false;
    }
}
