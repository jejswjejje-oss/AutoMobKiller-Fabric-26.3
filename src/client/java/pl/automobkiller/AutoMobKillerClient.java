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
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.*;

public final class AutoMobKillerClient implements ClientModInitializer {

    private static final double SEARCH_RANGE = 96.0;
    private static final double ATTACK_RANGE = 2.9;
    private static final float HEAL_AT = 12.0F;      // 6 serc
    private static final float FIGHT_FROM = 16.0F;   // 8 serc
    private static final int EAT_AT_OR_BELOW = 14;
    private static final int MAX_NODES = 5000;

    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("automobkiller", "main"));

    private final Random random = new Random();
    private final Map<Integer, Integer> ignored = new HashMap<>();

    private KeyMapping toggleKey;
    private boolean enabled;
    private boolean eating;
    private boolean healing;
    private Mob target;
    private BlockPos wanderGoal;
    private BlockPos fleeGoal;
    private List<BlockPos> path = new ArrayList<>();
    private int pathIndex;
    private int repathTimer;
    private int ticks;
    private int lastClickTick;
    private int eatCooldownTicks;
    private int stuckTicks;
    private Vec3 stuckPos = Vec3.ZERO;
    private boolean stuckInitialized;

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
        if (eatCooldownTicks > 0) {
            eatCooldownTicks--;
        }

        while (toggleKey.consumeClick()) {
            enabled = !enabled;
            reset();
            releaseControls(client);
            message(client, "AutoMobKiller: " + (enabled ? "WLACZONY" : "WYLACZONY"));
        }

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

        Level level = client.level;

        if (player.getHealth() <= HEAL_AT && !healing) {
            healing = true;
            target = null;
            wanderGoal = null;
            clearPath();
            message(client, "Malo zycia: lecze sie");
        } else if (healing && player.getHealth() >= FIGHT_FROM) {
            healing = false;
            fleeGoal = null;
            clearPath();
        }

        boolean busyEating = handleEating(client, player);

        if (busyEating) {
            stopMovement(client);
            client.options.keyJump.setDown(false);
            return;
        }

        if (healing) {
            flee(client, player, level);
            return;
        }

        triggerBot(client, player);

        if (target != null && (!target.isAlive()
                || target.distanceTo(player) > SEARCH_RANGE + 4)) {
            target = null;
            clearPath();
        }

        // Szukaj czesto, a podczas poscigu sprawdzaj, czy cos nie jest blizej
        if ((target == null && ticks % 5 == 0) || (target != null && ticks % 20 == 0)) {
            Mob closest = findTarget(level, player);

            if (closest != null && closest != target
                    && (target == null
                    || score(player, closest) + 6.0 < score(player, target))) {
                target = closest;
                wanderGoal = null;
                clearPath();
            }
        }

        if (target == null) {
            wander(client, player, level);
            return;
        }

        boolean inReach = target.getBoundingBox()
                .distanceToSqr(player.getEyePosition()) <= ATTACK_RANGE * ATTACK_RANGE;

        if (inReach && player.hasLineOfSight(target)) {
            clearPath();
            stopMovement(client);
            client.options.keyJump.setDown(false);
            selectWeapon(player);
            aimAt(client, player, target.position().add(0.0, target.getBbHeight() * 0.55, 0.0));
        } else if (!navigate(client, player, level, target.blockPosition(),
                player.distanceTo(target) > 6.0)) {
            ignored.put(target.getId(), ticks + 200);
            target = null;
            clearPath();
        }
    }

    // TRIGGERBOT

    private void triggerBot(Minecraft client, LocalPlayer player) {
        if (player.isUsingItem()) {
            return;
        }
        if (!(client.hitResult instanceof EntityHitResult hit)
                || !(hit.getEntity() instanceof Mob mob)
                || !(mob instanceof Enemy)
                || !mob.isAlive()
                || mob.isAlliedTo(player)) {
            return;
        }

        if (player.getAttackStrengthScale(0.0F) < 0.95F || ticks - lastClickTick < 3) {
            return;
        }

        KeyMapping.click(KeyMappingHelper.getBoundKeyOf(client.options.keyAttack));
        lastClickTick = ticks;
    }

    private Mob findTarget(Level level, LocalPlayer player) {
        ignored.values().removeIf(until -> until <= ticks);

        double searchRangeSqr = SEARCH_RANGE * SEARCH_RANGE;

        return level.getEntitiesOfClass(
                        Mob.class,
                        player.getBoundingBox().inflate(SEARCH_RANGE),
                        mob -> mob.isAlive()
                                && mob instanceof Enemy
                                && !mob.isAlliedTo(player)
                                && mob.distanceToSqr(player) <= searchRangeSqr
                                && !ignored.containsKey(mob.getId()))
                .stream()
                .min(Comparator.comparingDouble(mob -> score(player, mob)))
                .orElse(null);
    }

    // Im mniej, tym lepszy cel. Roznica wysokosci liczy sie mocniej
    private static double score(LocalPlayer player, Mob mob) {
        return player.distanceTo(mob) + 3.0 * Math.abs(mob.getY() - player.getY());
    }

    // SZUKANIE MOBOW PO MAPIE

    private void wander(Minecraft client, LocalPlayer player, Level level) {
        if (wanderGoal == null
                || wanderGoal.distManhattan(player.blockPosition()) <= 3) {
            double angle = Math.toRadians(player.getYRot() + random.nextInt(181) - 90);
            wanderGoal = ground(level, player, angle, 16 + random.nextInt(17));
            clearPath();

            if (wanderGoal == null) {
                stopMovement(client);
                if (client.hasSingleplayerServer()) {
                    player.setYRot(player.getYRot() + 10.0F);
                } else {
                    player.setYRot(player.getYRot() + 6.5F + (random.nextFloat() - 0.5F) * 3.0F);
                }
                return;
            }
        }

        if (!navigate(client, player, level, wanderGoal, false)) {
            wanderGoal = null;
            clearPath();
        }
    }

    // UCIECZKA PODCZAS LECZENIA

    private void flee(Minecraft client, LocalPlayer player, Level level) {
        Mob threat = level.getEntitiesOfClass(
                        Mob.class,
                        player.getBoundingBox().inflate(12.0),
                        mob -> mob.isAlive()
                                && mob instanceof Enemy
                                && !mob.isAlliedTo(player)
                                && mob.distanceToSqr(player) <= 12.0 * 12.0)
                .stream()
                .min(Comparator.comparingDouble(player::distanceTo))
                .orElse(null);

        if (threat == null) {
            fleeGoal = null;
            stopMovement(client);
            client.options.keyJump.setDown(false);
            return;
        }

        if (fleeGoal == null || fleeGoal.distManhattan(player.blockPosition()) <= 3
                || ticks % 20 == 0) {
            double away = Math.atan2(player.getZ() - threat.getZ(),
                    player.getX() - threat.getX()) - Math.PI / 2;
            fleeGoal = null;

            for (int turn : new int[] {0, 45, -45, 90, -90}) {
                fleeGoal = ground(level, player, away + Math.toRadians(turn), 12);
                if (fleeGoal != null) {
                    break;
                }
            }
        }

        if (fleeGoal == null || !navigate(client, player, level, fleeGoal, true)) {
            fleeGoal = null;
            stopMovement(client);
        }
    }

    private static BlockPos ground(Level level, LocalPlayer player, double angle, int distance) {
        int x = (int) Math.floor(player.getX() - Math.sin(angle) * distance);
        int z = (int) Math.floor(player.getZ() + Math.cos(angle) * distance);
        int y = player.blockPosition().getY();

        for (int offset = 6; offset >= -8; offset--) {
            BlockPos pos = new BlockPos(x, y + offset, z);
            if (standable(level, pos)) {
                return pos;
            }
        }
        return null;
    }

    // JEDZENIE Z HOTBARU

    private boolean handleEating(Minecraft client, LocalPlayer player) {
        int food = player.getFoodData().getFoodLevel();
        ItemStack held = player.getMainHandItem();

        if (eating) {
            boolean done = !isFood(held)
                    || (!healing && food >= 18)
                    || (food >= 20 && !isGoldenApple(held));

            if (done) {
                eating = false;
                eatCooldownTicks = 6;
                client.options.keyUse.setDown(false);
                return false;
            }

            client.options.keyUse.setDown(true);
            return true;
        }

        if (eatCooldownTicks > 0 || player.isUsingItem()) {
            return false;
        }

        int slot = -1;
        if (healing && !player.hasEffect(MobEffects.REGENERATION)) {
            slot = findSlot(player, true);
        }
        if (slot < 0 && (food <= EAT_AT_OR_BELOW || (healing && food < 20))) {
            slot = findSlot(player, false);
        }

        if (slot >= 0) {
            selectSlot(player, slot);
            eating = true;
            client.options.keyUse.setDown(true);
            return true;
        }

        return false;
    }

    private static void selectSlot(LocalPlayer player, int slot) {
        if (player.getInventory().getSelectedSlot() != slot) {
            player.getInventory().setSelectedSlot(slot);
        }
    }

    private static int findSlot(LocalPlayer player, boolean goldenOnly) {
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (goldenOnly ? isGoldenApple(stack) : isFood(stack) && !isGoldenApple(stack)) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean isGoldenApple(ItemStack stack) {
        return stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE);
    }

    private static boolean isFood(ItemStack stack) {
        return stack.has(DataComponents.FOOD)
                && !stack.is(Items.ROTTEN_FLESH)
                && !stack.is(Items.SPIDER_EYE)
                && !stack.is(Items.PUFFERFISH)
                && !stack.is(Items.CHORUS_FRUIT)
                && !stack.is(Items.POISONOUS_POTATO);
    }

    private static void selectWeapon(LocalPlayer player) {
        if (player.isUsingItem()) {
            return;
        }
        for (String type : new String[] {"_sword", "_axe"}) {
            for (int slot = 0; slot < 9; slot++) {
                String id = player.getInventory().getItem(slot).getItem().getDescriptionId();
                if (id.endsWith(type)) {
                    selectSlot(player, slot);
                    return;
                }
            }
        }
    }

    // CHODZENIE. Zwraca false, gdy nie da sie dojsc

    private boolean navigate(Minecraft client, LocalPlayer player, Level level,
                             BlockPos goal, boolean sprint) {
        if (!stuckInitialized) {
            stuckPos = player.position();
            stuckTicks = 0;
            stuckInitialized = true;
        }

        if (++stuckTicks >= 60) {
            boolean stuck = player.position().distanceToSqr(stuckPos) < 1.0;
            stuckTicks = 0;
            stuckPos = player.position();

            if (stuck) {
                return false;
            }
        }

        if (--repathTimer <= 0 && (player.onGround() || player.isInWater())) {
            path = findPath(level,
                    BlockPos.containing(player.getX(), player.getY() + 0.5, player.getZ()),
                    goal);
            pathIndex = 0;
            repathTimer = 20;
        }

        while (pathIndex < path.size()) {
            BlockPos next = path.get(pathIndex);
            double dx = next.getX() + 0.5 - player.getX();
            double dz = next.getZ() + 0.5 - player.getZ();

            if (dx * dx + dz * dz > 0.25 || Math.abs(next.getY() - player.getY()) > 1.0) {
                break;
            }
            pathIndex++;
        }

        if (pathIndex >= path.size()) {
            stopMovement(client);
            client.options.keyJump.setDown(false);
            return goal.distManhattan(player.blockPosition()) <= 3 || repathTimer > 0;
        }

        Vec3 next = Vec3.atBottomCenterOf(path.get(pathIndex));
        float error = aimAt(client, player, new Vec3(next.x, player.getEyeY(), next.z));

        boolean facing = error < 45.0F;
        client.options.keyUp.setDown(facing);
        client.options.keySprint.setDown(facing && sprint);
        client.options.keyJump.setDown(player.isInWater()
                || (facing && next.y > player.getY() + 0.5));
        return true;
    }

    // A*

    private static List<BlockPos> findPath(Level level, BlockPos start, BlockPos goal) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Map<BlockPos, BlockPos> parents = new HashMap<>();
        Map<BlockPos, Integer> costs = new HashMap<>();

        open.add(new Node(start, 0, start.distManhattan(goal)));
        costs.put(start, 0);
        BlockPos best = start;
        int visited = 0;

        while (!open.isEmpty() && visited++ < MAX_NODES) {
            Node node = open.poll();
            BlockPos current = node.pos();

            if (node.cost() > costs.get(current)) {
                continue;
            }

            if (current.distManhattan(goal) < best.distManhattan(goal)) {
                best = current;
            }

            if (current.distManhattan(goal) <= 2) {
                break;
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

        List<BlockPos> result = new ArrayList<>();
        for (BlockPos p = best; !p.equals(start); p = parents.get(p)) {
            result.add(p);
        }
        Collections.reverse(result);
        return result;
    }

    private static BlockPos neighbor(Level level, BlockPos from, Direction direction) {
        BlockPos side = from.relative(direction);

        if (standable(level, side)) {
            return side;
        }

        if (passable(level, from.above(2)) && standable(level, side.above())) {
            return side.above();
        }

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

    // Zwraca, o ile stopni w poziomie postac nie patrzy jeszcze na cel
    private float aimAt(Minecraft client, LocalPlayer player, Vec3 point) {
        Vec3 delta = point.subtract(player.getEyePosition());
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);

        float yaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, horizontal));
        float yawDiff = Mth.wrapDegrees(yaw - player.getYRot());
        float pitchDiff = Mth.clamp(pitch - player.getXRot(), -90.0F, 90.0F);

        if (client.hasSingleplayerServer()) {
            float stepYaw = Mth.clamp(yawDiff * 0.45F, -20.0F, 20.0F);
            player.setYRot(player.getYRot() + stepYaw);
            player.setXRot(Mth.clamp(player.getXRot()
                    + Mth.clamp(pitchDiff * 0.35F, -10.0F, 10.0F), -90.0F, 90.0F));
            return Math.abs(yawDiff - stepYaw);
        }

        // Multiplayer: plynny obrot z limitem predkosci i lekkim szumem
        float factorYaw = Math.abs(yawDiff) > 45.0F ? 0.22F : 0.36F;
        float maxStepYaw = Math.abs(yawDiff) > 90.0F ? 18.0F : 13.5F;
        float jitterYaw = (random.nextFloat() - 0.5F) * (Math.abs(yawDiff) > 5.0F ? 1.8F : 0.35F);
        float stepYaw = Mth.clamp(yawDiff * factorYaw + jitterYaw, -maxStepYaw, maxStepYaw);

        float factorPitch = 0.28F;
        float jitterPitch = (random.nextFloat() - 0.5F) * (Math.abs(pitchDiff) > 4.0F ? 1.1F : 0.2F);
        float stepPitch = Mth.clamp(pitchDiff * factorPitch + jitterPitch, -7.5F, 7.5F);

        float nextYaw = player.getYRot() + stepYaw;
        float nextPitch = Mth.clamp(player.getXRot() + stepPitch, -90.0F, 90.0F);

        player.setYRot(nextYaw);
        player.setXRot(nextPitch);

        return Math.abs(Mth.wrapDegrees(yaw - nextYaw));
    }

    private static void message(Minecraft client, String text) {
        if (client.player != null) {
            client.gui.hud.setOverlayMessage(Component.literal(text), true);
        }
    }

    private void clearPath() {
        path.clear();
        pathIndex = 0;
        repathTimer = 0;
        stuckTicks = 0;
        stuckInitialized = false;
    }

    private void reset() {
        target = null;
        wanderGoal = null;
        fleeGoal = null;
        healing = false;
        eating = false;
        eatCooldownTicks = 0;
        ignored.clear();
        clearPath();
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
