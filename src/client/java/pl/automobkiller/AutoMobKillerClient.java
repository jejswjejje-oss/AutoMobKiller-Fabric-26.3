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
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.*;

/**
 * AutoMobKiller - tryb automatycznego farmienia mobow.
 *
 * Sterowanie:
 *   P - wlacz / wylacz
 *
 * Bot trzyma sie obszaru wokol miejsca wlaczenia, patroluje go, wybiera cele,
 * podchodzi do nich, natychmiast ustawia celownik w zasiegu ataku i atakuje
 * z zachowaniem normalnego cooldownu Minecrafta.
 */
public final class AutoMobKillerClient implements ClientModInitializer {

    // Konfiguracja farmienia
    private static final double SEARCH_RANGE = 48.0;
    private static final double ATTACK_RANGE = 2.9;
    private static final double FARM_RADIUS = 12.0;
    private static final double TARGET_CENTER_LIMIT = FARM_RADIUS + 24.0;
    private static final int PATROL_MIN_DISTANCE = 3;
    private static final int PATROL_MAX_DISTANCE = 10;

    // Przetrwanie
    private static final float HEAL_AT = 12.0F;       // 6 serc
    private static final float FIGHT_FROM = 16.0F;    // 8 serc
    private static final int EAT_AT_OR_BELOW = 16;

    // Nawigacja
    private static final int MAX_NODES = 7000;
    private static final int REPATH_TICKS = 12;
    private static final int STUCK_CHECK_TICKS = 50;
    private static final int IGNORE_TARGET_TICKS = 160;

    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("automobkiller", "main"));

    private final Random random = new Random();
    private final Map<Integer, Integer> ignored = new HashMap<>();

    private KeyMapping toggleKey;
    private boolean enabled;
    private boolean eating;
    private boolean healing;

    private Mob target;
    private BlockPos farmCenter;
    private BlockPos wanderGoal;
    private BlockPos fleeGoal;

    private List<BlockPos> path = new ArrayList<>();
    private int pathIndex;
    private int repathTimer;
    private int ticks;
    private int lastAttackTick = -1000;
    private int eatCooldownTicks;
    private int stuckTicks;
    private Vec3 stuckPos = Vec3.ZERO;
    private boolean stuckInitialized;

    private record Node(BlockPos pos, double cost, double score) {}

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

        // Punkt wlaczenia moda jest srodkiem obszaru farmienia.
        if (farmCenter == null) {
            farmCenter = player.blockPosition();
        }

        // Tryb awaryjny: ucieczka i leczenie po utracie zdrowia.
        if (player.getHealth() <= HEAL_AT && !healing) {
            healing = true;
            target = null;
            wanderGoal = null;
            clearPath();
            message(client, "Malo zycia: wycofuje sie i lecze");
        } else if (healing && player.getHealth() >= FIGHT_FROM) {
            healing = false;
            fleeGoal = null;
            wanderGoal = null;
            clearPath();
            message(client, "Zdrowie odzyskane: wracam do farmienia");
        }

        if (handleEating(client, player)) {
            stopMovement(client);
            client.options.keyJump.setDown(false);
            return;
        }

        if (healing) {
            flee(client, player, level);
            return;
        }

        // Porzucony, martwy lub zbyt daleki cel nie blokuje dalszego farmienia.
        if (target != null && (!target.isAlive()
                || target.distanceTo(player) > SEARCH_RANGE + 4.0
                || !insideFarmLimit(target))) {
            target = null;
            clearPath();
        }

        // Wyszukiwanie celow czesciej, gdy bot niczego nie goni.
        int scanInterval = target == null ? 5 : 12;
        if (ticks % scanInterval == 0) {
            Mob candidate = findTarget(level, player);

            if (candidate != null && candidate != target
                    && (target == null
                    || score(player, candidate) + 5.0 < score(player, target))) {
                target = candidate;
                wanderGoal = null;
                clearPath();
            }
        }

        if (target == null) {
            // Brak mobow: patroluj niewielki obszar zamiast odchodzic daleko od farmy.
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

            // Walka: blyskawiczne ustawienie celownika na aktualnym celu.
            aimInstantly(player, target.position().add(
                    0.0, target.getBbHeight() * 0.55, 0.0));

            // Uzywa standardowego mechanizmu ataku klienta i cooldownu broni.
            attackTarget(client, player, target);
        } else {
            // Podczas poscigu ruch pozostaje plynny, bez nerwowego obracania kamery.
            boolean sprint = player.distanceTo(target) > 6.0;
            if (!navigate(client, player, level, target.blockPosition(), sprint)) {
                ignored.put(target.getId(), ticks + IGNORE_TARGET_TICKS);
                target = null;
                clearPath();
            }
        }
    }

    // ATAK

    private void attackTarget(Minecraft client, LocalPlayer player, Mob mob) {
        if (!mob.isAlive() || player.isUsingItem()) {
            return;
        }

        if (player.getAttackStrengthScale(0.5F) < 0.94F
                || ticks - lastAttackTick < 2) {
            return;
        }

        client.gameMode.attack(player, mob);
        lastAttackTick = ticks;
    }

    private Mob findTarget(Level level, LocalPlayer player) {
        ignored.values().removeIf(until -> until <= ticks);

        double searchRangeSqr = SEARCH_RANGE * SEARCH_RANGE;
        double farmLimitSqr = TARGET_CENTER_LIMIT * TARGET_CENTER_LIMIT;
        Vec3 center = farmCenter == null ? player.position()
                : new Vec3(farmCenter.getX() + 0.5, farmCenter.getY(), farmCenter.getZ() + 0.5);

        return level.getEntitiesOfClass(
                        Mob.class,
                        player.getBoundingBox().inflate(SEARCH_RANGE),
                        mob -> mob.isAlive()
                                && mob instanceof Enemy
                                && !mob.isAlliedTo(player)
                                && mob.distanceToSqr(player) <= searchRangeSqr
                                && mob.distanceToSqr(center) <= farmLimitSqr
                                && !ignored.containsKey(mob.getId()))
                .stream()
                .min(Comparator.comparingDouble(mob -> score(player, mob)))
                .orElse(null);
    }

    private boolean insideFarmLimit(Mob mob) {
        if (farmCenter == null) {
            return true;
        }
        double cx = farmCenter.getX() + 0.5;
        double cy = farmCenter.getY();
        double cz = farmCenter.getZ() + 0.5;
        double dx = mob.getX() - cx;
        double dy = mob.getY() - cy;
        double dz = mob.getZ() - cz;
        return dx * dx + dy * dy + dz * dz
                <= TARGET_CENTER_LIMIT * TARGET_CENTER_LIMIT;
    }

    // Mniejszy wynik oznacza lepszy cel. Preferuj bliskie moby i te, do ktorych jest LOS.
    private static double score(LocalPlayer player, Mob mob) {
        double distance = player.distanceTo(mob);
        double heightPenalty = Math.abs(mob.getY() - player.getY()) * 2.25;
        double visibilityPenalty = player.hasLineOfSight(mob) ? 0.0 : 6.0;
        return distance + heightPenalty + visibilityPenalty;
    }

    // PATROL W OBSZARZE FARMY

    private void wander(Minecraft client, LocalPlayer player, Level level) {
        if (farmCenter == null) {
            farmCenter = player.blockPosition();
        }

        if (wanderGoal == null || wanderGoal.distManhattan(player.blockPosition()) <= 3) {
            wanderGoal = null;

            for (int attempt = 0; attempt < 12 && wanderGoal == null; attempt++) {
                double angle = random.nextDouble() * Math.PI * 2.0;
                int distance = PATROL_MIN_DISTANCE
                        + random.nextInt(PATROL_MAX_DISTANCE - PATROL_MIN_DISTANCE + 1);
                BlockPos candidate = groundAround(level, farmCenter, angle, distance);

                if (candidate != null) {
                    wanderGoal = candidate;
                }
            }

            clearPath();

            if (wanderGoal == null) {
                stopMovement(client);
                client.options.keyJump.setDown(false);
                // Delikatne skanowanie otoczenia, gdy nie ma bezpiecznego punktu patrolu.
                if (ticks % 4 == 0) {
                    player.setYRot(player.getYRot() + 3.0F);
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
                || ticks % 16 == 0) {
            double away = Math.atan2(player.getZ() - threat.getZ(),
                    player.getX() - threat.getX()) - Math.PI / 2.0;
            fleeGoal = null;

            // Sprawdz kilka kierunkow ucieczki, aby nie biec w sciane lub przepasc.
            for (int turn : new int[] {0, 45, -45, 90, -90, 135, -135, 180}) {
                BlockPos candidate = ground(level, player, away + Math.toRadians(turn), 12);
                if (candidate != null) {
                    fleeGoal = candidate;
                    break;
                }
            }
        }

        if (fleeGoal == null || !navigate(client, player, level, fleeGoal, true)) {
            fleeGoal = null;
            stopMovement(client);
            client.options.keyJump.setDown(false);
        }
    }

    private static BlockPos groundAround(Level level, BlockPos center,
                                         double angle, int distance) {
        int x = (int) Math.floor(center.getX() + 0.5 - Math.sin(angle) * distance);
        int z = (int) Math.floor(center.getZ() + 0.5 + Math.cos(angle) * distance);
        int y = center.getY();

        for (int offset = 8; offset >= -10; offset--) {
            BlockPos pos = new BlockPos(x, y + offset, z);
            if (standable(level, pos)) {
                return pos;
            }
        }
        return null;
    }

    private static BlockPos ground(Level level, LocalPlayer player,
                                   double angle, int distance) {
        int x = (int) Math.floor(player.getX() - Math.sin(angle) * distance);
        int z = (int) Math.floor(player.getZ() + Math.cos(angle) * distance);
        int y = player.blockPosition().getY();

        for (int offset = 8; offset >= -10; offset--) {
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
                eatCooldownTicks = 8;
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
            if (goldenOnly
                    ? isGoldenApple(stack)
                    : isFood(stack) && !isGoldenApple(stack)) {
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

    // Wybieraj najlepszy dostepny miecz, a dopiero potem topor.
    // Prosty ranking materialow: netherite > diamond > iron > stone > gold > wood.
    private static void selectWeapon(LocalPlayer player) {
        if (player.isUsingItem()) {
            return;
        }

        int bestSlot = -1;
        int bestScore = Integer.MIN_VALUE;

        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            String id = stack.getItem().getDescriptionId();

            boolean sword = id.endsWith("_sword");
            boolean axe = id.endsWith("_axe");
            if (!sword && !axe) {
                continue;
            }

            int materialScore = materialScore(id);
            int weaponScore = (sword ? 100 : 70) + materialScore;
            if (weaponScore > bestScore) {
                bestScore = weaponScore;
                bestSlot = slot;
            }
        }

        if (bestSlot >= 0) {
            selectSlot(player, bestSlot);
        }
    }

    private static int materialScore(String id) {
        if (id.contains("netherite")) return 7;
        if (id.contains("diamond")) return 6;
        if (id.contains("iron")) return 5;
        if (id.contains("stone")) return 4;
        if (id.contains("golden")) return 3;
        if (id.contains("wooden")) return 2;
        return 1;
    }

    // NAWIGACJA

    private boolean navigate(Minecraft client, LocalPlayer player, Level level,
                             BlockPos goal, boolean sprint) {
        if (!stuckInitialized) {
            stuckPos = player.position();
            stuckTicks = 0;
            stuckInitialized = true;
        }

        if (++stuckTicks >= STUCK_CHECK_TICKS) {
            boolean stuck = player.position().distanceToSqr(stuckPos) < 1.0;
            stuckTicks = 0;
            stuckPos = player.position();

            if (stuck) {
                return false;
            }
        }

        if (--repathTimer <= 0 && (player.onGround() || player.isInWater())) {
            BlockPos start = BlockPos.containing(
                    player.getX(), player.getY() + 0.5, player.getZ());
            path = findPath(level, start, goal);
            pathIndex = 0;
            repathTimer = REPATH_TICKS;

            if (path.isEmpty() && goal.distManhattan(player.blockPosition()) > 3) {
                stopMovement(client);
                client.options.keyJump.setDown(false);
                return false;
            }
        }

        while (pathIndex < path.size()) {
            BlockPos next = path.get(pathIndex);
            double dx = next.getX() + 0.5 - player.getX();
            double dz = next.getZ() + 0.5 - player.getZ();

            if (dx * dx + dz * dz > 0.25
                    || Math.abs(next.getY() - player.getY()) > 1.0) {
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
        float error = turnTowardMovement(player, next);

        boolean facing = error < 30.0F;
        client.options.keyUp.setDown(facing);
        client.options.keySprint.setDown(facing && sprint && error < 12.0F);
        client.options.keyJump.setDown(player.isInWater()
                || (facing && next.y > player.getY() + 0.5));
        return true;
    }

    // A* - koszt uwzglednia takze zmiany wysokosci.

    private static List<BlockPos> findPath(Level level, BlockPos start, BlockPos goal) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Map<BlockPos, BlockPos> parents = new HashMap<>();
        Map<BlockPos, Double> costs = new HashMap<>();

        open.add(new Node(start, 0.0, heuristic(start, goal)));
        costs.put(start, 0.0);

        BlockPos best = start;
        double bestHeuristic = heuristic(start, goal);
        int visited = 0;

        while (!open.isEmpty() && visited++ < MAX_NODES) {
            Node node = open.poll();
            BlockPos current = node.pos();
            Double knownCost = costs.get(current);

            if (knownCost == null || node.cost() > knownCost + 0.0001) {
                continue;
            }

            double currentHeuristic = heuristic(current, goal);
            if (currentHeuristic < bestHeuristic) {
                best = current;
                bestHeuristic = currentHeuristic;
            }

            if (horizontalDistance(current, goal) <= 1
                    && Math.abs(current.getY() - goal.getY()) <= 2) {
                best = current;
                break;
            }

            for (Direction direction : Direction.Plane.HORIZONTAL) {
                BlockPos next = neighbor(level, current, direction);
                if (next == null) {
                    continue;
                }

                int verticalChange = Math.abs(next.getY() - current.getY());
                double nextCost = node.cost() + 1.0 + verticalChange * 0.35;

                if (nextCost < costs.getOrDefault(next, Double.POSITIVE_INFINITY)) {
                    costs.put(next, nextCost);
                    parents.put(next, current);
                    open.add(new Node(next, nextCost,
                            nextCost + heuristic(next, goal)));
                }
            }
        }

        List<BlockPos> result = new ArrayList<>();
        BlockPos cursor = best;
        while (!cursor.equals(start)) {
            result.add(cursor);
            cursor = parents.get(cursor);
            if (cursor == null) {
                result.clear();
                break;
            }
        }

        Collections.reverse(result);
        return result;
    }

    private static double heuristic(BlockPos a, BlockPos b) {
        int horizontal = Math.abs(a.getX() - b.getX()) + Math.abs(a.getZ() - b.getZ());
        int vertical = Math.abs(a.getY() - b.getY());
        return horizontal + vertical * 0.25;
    }

    private static int horizontalDistance(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getZ() - b.getZ());
    }

    private static BlockPos neighbor(Level level, BlockPos from, Direction direction) {
        BlockPos side = from.relative(direction);

        if (standable(level, side)) {
            return side;
        }

        // Wejscie o jeden blok wyzej.
        if (passable(level, from.above(2)) && standable(level, side.above())) {
            return side.above();
        }

        // Bezpieczne zejscie maksymalnie o trzy bloki.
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

        BlockPos below = pos.below();
        BlockState floor = level.getBlockState(below);
        VoxelShape shape = floor.getCollisionShape(level, below);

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

    // Plynny obrot kamery w czasie chodzenia.
    private static float turnTowardMovement(LocalPlayer player, Vec3 point) {
        double dx = point.x - player.getX();
        double dz = point.z - player.getZ();
        float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float yawDiff = Mth.wrapDegrees(targetYaw - player.getYRot());

        float maxTurn = Math.abs(yawDiff) > 75.0F ? 8.0F : 5.0F;
        float step = Mth.clamp(yawDiff, -maxTurn, maxTurn);
        player.setYRot(player.getYRot() + step);

        return Math.abs(yawDiff - step);
    }

    // Natychmiastowe namierzenie przeciwnika w zasiegu ataku.
    private static void aimInstantly(LocalPlayer player, Vec3 point) {
        Vec3 delta = point.subtract(player.getEyePosition());
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);

        float yaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, horizontal));

        player.setYRot(yaw);
        player.setXRot(Mth.clamp(pitch, -90.0F, 90.0F));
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
        farmCenter = null;
        wanderGoal = null;
        fleeGoal = null;
        healing = false;
        eating = false;
        eatCooldownTicks = 0;
        lastAttackTick = -1000;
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
