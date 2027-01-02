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
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import pl.automobkiller.core.MobMemory;
import pl.automobkiller.combat.SmartCombatAI;
import pl.automobkiller.visuals.VisualManager;

import java.util.*;

public final class AutoMobKillerClient implements ClientModInitializer {

    private static final double ATTACK_RANGE = 2.9;

    private final Random random = new Random();
    private final MobMemory mobMemory = new MobMemory();
    private final VisualManager visuals = new VisualManager();
    private final Map<Integer, Integer> ignored = new HashMap<>();

    private KeyMapping toggleKey, menuKey;
    private boolean enabled, eating, healing;
    private Mob target;
    private BlockPos memoryGoal;
    private int memoryGoalUntil;
    private BlockPos wanderGoal, fleeGoal;
    private List<BlockPos> path = new ArrayList<>();
    private int pathIndex, repathTimer, ticks, lastClickTick, stuckTicks, fails;
    private Vec3 stuckPos = Vec3.ZERO;

    private record Node(BlockPos pos, int cost, double score) {}

    @Override
    public void onInitializeClient() {
        Settings.load();
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("automobkiller", "main"));
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.automobkiller.toggle", InputConstants.Type.KEYBOARD,
                InputConstants.KEY_P, category));
        menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.automobkiller.menu", InputConstants.Type.KEYBOARD,
                InputConstants.KEY_O, category));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {
        ticks++;
        while (menuKey.consumeClick()) {
            if (client.gui.screen() == null) client.gui.setScreen(new SettingsScreen());
        }
        while (toggleKey.consumeClick()) {
            enabled = !enabled;
            reset();
            releaseControls(client);
            message(client, "AutoMobKiller: " + (enabled ? "WLACZONY" : "WYLACZONY"));
        }
        if (!enabled) return;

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
        if (Settings.mobMemory) {
            List<Mob> seen = level.getEntitiesOfClass(Mob.class,
                    player.getBoundingBox().inflate(Settings.searchRange), mob -> mob.isAlive());
            mobMemory.observeNearby(level, seen, ticks);
        } else {
            mobMemory.clear();
        }
        visuals.tick(level, player, Settings.targetEsp, Settings.searchRange);

        if (!Settings.retreat) {
            healing = false;
        } else if (player.getHealth() <= Settings.healHearts * 2) {
            healing = true;
        } else if (player.getHealth() >= Settings.fightHearts * 2) {
            healing = false;
        }

        if (handleEating(client, player, level)) {
            if (healing) {
                flee(client, player, level);
            } else {
                stopMovement(client);
                client.options.keyJump.setDown(false);
            }
            return;
        }
        if (healing) {
            flee(client, player, level);
            return;
        }

        triggerBot(client, player);
        updateTarget(level, player);

        if (target == null) {
            if (memoryGoal != null && ticks <= memoryGoalUntil) {
                if (memoryGoal.distManhattan(player.blockPosition()) <= 3
                        || !navigate(client, player, level, memoryGoal, false)) {
                    memoryGoal = null;
                    clearPath();
                }
                return;
            }
            memoryGoal = null;
            if (Settings.wander) {
                wander(client, player, level);
            } else {
                releaseControls(client);
            }
            return;
        }

        if (ticks % 10 == 0 && (Settings.targetHealth || Settings.distanceDisplay)) {
            StringBuilder status = new StringBuilder(target.getName().getString());
            if (Settings.targetHealth) status.append(" | HP ")
                    .append(String.format(java.util.Locale.ROOT, "%.1f/%.1f", target.getHealth(), target.getMaxHealth()));
            if (Settings.distanceDisplay) status.append(" | ")
                    .append(String.format(java.util.Locale.ROOT, "%.1fm", player.distanceTo(target)));
            if (Settings.mobMemory) status.append(" | Pamiec: ").append(mobMemory.size());
            message(client, status.toString());
        }

        boolean inReach = target.getBoundingBox()
                .distanceToSqr(player.getEyePosition()) <= ATTACK_RANGE * ATTACK_RANGE;

        if (inReach && player.hasLineOfSight(target)) {
            clearPath();
            fails = 0;
            stopMovement(client);
            client.options.keyJump.setDown(false);
            selectWeapon(player);
            aimAt(client, player, target.position().add(0, target.getBbHeight() * 0.55, 0));
        } else if (!navigate(client, player, level, target.blockPosition(),
                player.distanceTo(target) > 5.0)) {
            clearPath();
            // Rezygnuje dopiero po kilku nieudanych probach i tylko na chwile
            if (++fails >= 4) {
                ignored.put(target.getId(), ticks + 100);
                target = null;
                fails = 0;
            }
        }
    }

    // Cel zostaje az do smierci. Wyjatek: inny mob w zasiegu, gdy ten jest poza nim
    private void updateTarget(Level level, LocalPlayer player) {
        if (target != null && (!target.isAlive() || !isValid(player, target)
                || target.distanceTo(player) > Settings.searchRange + 16)) {
            if (Settings.mobMemory && target.isAlive()) {
                mobMemory.find(target.getUUID()).ifPresent(entry -> {
                    memoryGoal = entry.lastPosition();
                    memoryGoalUntil = ticks + 100;
                });
            }
            target = null;
            clearPath();
        }
        boolean needNew = target == null && ticks % 5 == 0;
        boolean checkNear = target != null && ticks % 10 == 0
                && target.distanceTo(player) > 4.0;
        if (!needNew && !checkNear) return;

        Mob closest = findTarget(level, player);
        if (closest == null || closest == target) return;
        if (target == null || closest.distanceTo(player) <= 3.5) {
            target = closest;
            memoryGoal = null;
            wanderGoal = null;
            fails = 0;
            clearPath();
        }
    }

    private static boolean isValid(LocalPlayer player, Mob mob) {
        return mob.isAlive()
                && (!Settings.hostileOnly || mob instanceof Enemy)
                && (Settings.creepers || !(mob instanceof Creeper))
                && !mob.isAlliedTo(player);
    }

    private Mob findTarget(Level level, LocalPlayer player) {
        ignored.values().removeIf(until -> until <= ticks);
        return level.getEntitiesOfClass(Mob.class,
                        player.getBoundingBox().inflate(Settings.searchRange),
                        mob -> isValid(player, mob) && !ignored.containsKey(mob.getId()))
                .stream()
                .min(Comparator.comparingDouble(mob -> Settings.smartCombat
                        ? SmartCombatAI.score(player, mob)
                        : player.distanceTo(mob) + 3.0 * Math.abs(mob.getY() - player.getY())))
                .orElse(null);
    }

    private void triggerBot(Minecraft client, LocalPlayer player) {
        if (player.isUsingItem()
                || !(client.hitResult instanceof EntityHitResult hit)
                || !(hit.getEntity() instanceof Mob mob)
                || !isValid(player, mob)
                || player.getAttackStrengthScale(0.0F) < 0.95F
                || ticks - lastClickTick < 3) {
            return;
        }
        KeyMapping.click(KeyMappingHelper.getBoundKeyOf(client.options.keyAttack));
        lastClickTick = ticks;
    }

    // JEDZENIE

    private boolean handleEating(Minecraft client, LocalPlayer player, Level level) {
        int food = player.getFoodData().getFoodLevel();
        ItemStack held = player.getMainHandItem();
        boolean danger = !healing && !level.getEntitiesOfClass(Mob.class,
                player.getBoundingBox().inflate(5.0),
                mob -> mob instanceof Enemy && isValid(player, mob)).isEmpty();

        if (eating) {
            boolean done = !Settings.autoEat || danger || !isFood(held)
                    || (!healing && food >= 18)
                    || (food >= 20 && !isGoldenApple(held));
            if (done) {
                eating = false;
                client.options.keyUse.setDown(false);
                return false;
            }
            client.options.keyUse.setDown(true);
            return true;
        }

        if (!Settings.autoEat || danger || player.isUsingItem()) return false;

        int slot = -1;
        if (healing && !player.hasEffect(MobEffects.REGENERATION)) slot = findSlot(player, true);
        if (slot < 0 && (food <= Settings.eatAt || (healing && food < 20))) {
            slot = findSlot(player, false);
        }
        if (slot < 0) return false;

        player.getInventory().setSelectedSlot(slot);
        eating = true;
        client.options.keyUse.setDown(true);
        return true;
    }

    private static int findSlot(LocalPlayer player, boolean golden) {
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (golden ? isGoldenApple(stack) : isFood(stack) && !isGoldenApple(stack)) return slot;
        }
        return -1;
    }

    private static boolean isGoldenApple(ItemStack stack) {
        return stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE);
    }

    private static boolean isFood(ItemStack stack) {
        return stack.has(DataComponents.FOOD)
                && !stack.is(Items.ROTTEN_FLESH) && !stack.is(Items.SPIDER_EYE)
                && !stack.is(Items.PUFFERFISH) && !stack.is(Items.CHORUS_FRUIT)
                && !stack.is(Items.POISONOUS_POTATO);
    }

    private static void selectWeapon(LocalPlayer player) {
        for (String type : new String[] {"_sword", "_axe"}) {
            for (int slot = 0; slot < 9; slot++) {
                String id = player.getInventory().getItem(slot).getItem().getDescriptionId();
                if (id.endsWith(type)) {
                    if (player.getInventory().getSelectedSlot() != slot) {
                        player.getInventory().setSelectedSlot(slot);
                    }
                    return;
                }
            }
        }
    }

    // RUCH

    private void wander(Minecraft client, LocalPlayer player, Level level) {
        if (wanderGoal == null || wanderGoal.distManhattan(player.blockPosition()) <= 3) {
            double angle = Math.toRadians(player.getYRot() + random.nextInt(181) - 90);
            wanderGoal = ground(level, player, angle, 16 + random.nextInt(17));
            clearPath();
            if (wanderGoal == null) {
                stopMovement(client);
                player.setYRot(player.getYRot() + 20.0F);
                return;
            }
        }
        if (!navigate(client, player, level, wanderGoal, false)) {
            wanderGoal = null;
            clearPath();
        }
    }

    private void flee(Minecraft client, LocalPlayer player, Level level) {
        Mob threat = level.getEntitiesOfClass(Mob.class,
                        player.getBoundingBox().inflate(12.0),
                        mob -> mob.isAlive() && mob instanceof Enemy)
                .stream()
                .min(Comparator.comparingDouble(player::distanceTo))
                .orElse(null);
        if (threat == null) {
            stopMovement(client);
            client.options.keyJump.setDown(false);
            return;
        }
        if (fleeGoal == null || ticks % 20 == 0) {
            double away = Math.atan2(player.getZ() - threat.getZ(),
                    player.getX() - threat.getX()) - Math.PI / 2;
            fleeGoal = null;
            for (int turn : new int[] {0, 45, -45, 90, -90}) {
                fleeGoal = ground(level, player, away + Math.toRadians(turn), 12);
                if (fleeGoal != null) break;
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
        for (int offset = 6; offset >= -8; offset--) {
            BlockPos pos = new BlockPos(x, player.blockPosition().getY() + offset, z);
            if (standable(level, pos)) return pos;
        }
        return null;
    }

    private boolean navigate(Minecraft client, LocalPlayer player, Level level,
                             BlockPos goal, boolean sprint) {
        if (++stuckTicks >= 60) {
            boolean stuck = player.position().distanceToSqr(stuckPos) < 1.0;
            stuckTicks = 0;
            stuckPos = player.position();
            if (stuck) return false;
        }
        if (--repathTimer <= 0 && (player.onGround() || player.isInWater())) {
            path = findPath(level,
                    BlockPos.containing(player.getX(), player.getY() + 0.5, player.getZ()), goal);
            pathIndex = 0;
            repathTimer = 10;
        }
        while (pathIndex < path.size()) {
            BlockPos next = path.get(pathIndex);
            double dx = next.getX() + 0.5 - player.getX();
            double dz = next.getZ() + 0.5 - player.getZ();
            if (dx * dx + dz * dz > 0.25 || Math.abs(next.getY() - player.getY()) > 1.0) break;
            pathIndex++;
        }

        Vec3 next;
        if (pathIndex < path.size()) {
            next = Vec3.atBottomCenterOf(path.get(pathIndex));
        } else if (goal.distManhattan(player.blockPosition()) <= 5) {
            // Koniec trasy blisko celu: idz prosto, zamiast stawac
            next = Vec3.atBottomCenterOf(goal);
        } else {
            stopMovement(client);
            return repathTimer > 0;
        }

        float error = aimAt(client, player, new Vec3(next.x, player.getEyeY(), next.z));
        boolean facing = error < 45.0F;
        client.options.keyUp.setDown(facing);
        client.options.keySprint.setDown(facing && sprint && Settings.sprint);
        client.options.keyJump.setDown(player.isInWater()
                || (facing && next.y > player.getY() + 0.5));
        return true;
    }

    private static List<BlockPos> findPath(Level level, BlockPos start, BlockPos goal) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Map<BlockPos, BlockPos> parents = new HashMap<>();
        Map<BlockPos, Integer> costs = new HashMap<>();
        open.add(new Node(start, 0, start.distManhattan(goal)));
        costs.put(start, 0);
        BlockPos best = start;
        int visited = 0;

        while (!open.isEmpty() && visited++ < 5000) {
            Node node = open.poll();
            BlockPos current = node.pos();
            if (node.cost() > costs.get(current)) continue;
            if (current.distManhattan(goal) < best.distManhattan(goal)) best = current;
            if (current.distManhattan(goal) <= 1) break;

            for (Direction direction : Direction.Plane.HORIZONTAL) {
                BlockPos next = neighbor(level, current, direction);
                if (next == null) continue;
                int cost = node.cost() + 1;
                if (cost < costs.getOrDefault(next, Integer.MAX_VALUE)) {
                    costs.put(next, cost);
                    parents.put(next, current);
                    open.add(new Node(next, cost, cost + next.distManhattan(goal)));
                }
            }
        }
        List<BlockPos> result = new ArrayList<>();
        for (BlockPos p = best; !p.equals(start); p = parents.get(p)) result.add(p);
        Collections.reverse(result);
        return result;
    }

    private static BlockPos neighbor(Level level, BlockPos from, Direction direction) {
        BlockPos side = from.relative(direction);
        if (standable(level, side)) return side;
        if (passable(level, from.above(2)) && standable(level, side.above())) return side.above();
        if (passable(level, side) && passable(level, side.above())) {
            for (int drop = 1; drop <= 3; drop++) {
                BlockPos lower = side.below(drop);
                if (standable(level, lower)) return lower;
                if (!passable(level, lower)) break;
            }
        }
        return null;
    }

    private static boolean standable(Level level, BlockPos pos) {
        if (!passable(level, pos) || !passable(level, pos.above())) return false;
        if (level.getBlockState(pos).is(Blocks.WATER)) return true;
        BlockState floor = level.getBlockState(pos.below());
        VoxelShape shape = floor.getCollisionShape(level, pos.below());
        return !shape.isEmpty() && shape.max(Direction.Axis.Y) <= 1.0
                && !floor.is(Blocks.MAGMA_BLOCK) && !floor.is(Blocks.CACTUS);
    }

    private static boolean passable(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty()
                && !state.is(Blocks.LAVA) && !state.is(Blocks.FIRE)
                && !state.is(Blocks.SOUL_FIRE);
    }

    private static float aimAt(Minecraft client, LocalPlayer player, Vec3 point) {
        Vec3 delta = point.subtract(player.getEyePosition());
        float yaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0);
        float pitch = (float) -Math.toDegrees(
                Math.atan2(delta.y, Math.hypot(delta.x, delta.z)));
        float yawDiff = Mth.wrapDegrees(yaw - player.getYRot());

        // Plynny obrot tylko w singleplayerze
        if (Settings.smoothCamera && client.hasSingleplayerServer()) {
            float step = Mth.clamp(yawDiff * 0.5F, -30.0F, 30.0F);
            player.setYRot(player.getYRot() + step);
            player.setXRot(player.getXRot()
                    + Mth.clamp((pitch - player.getXRot()) * 0.5F, -20.0F, 20.0F));
            return Math.abs(yawDiff - step);
        }
        player.setYRot(player.getYRot() + yawDiff);
        player.setXRot(pitch);
        return 0.0F;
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
    }

    private void reset() {
        mobMemory.clear();
        target = null;
        memoryGoal = null;
        memoryGoalUntil = 0;
        wanderGoal = null;
        fleeGoal = null;
        healing = false;
        eating = false;
        fails = 0;
        ignored.clear();
        clearPath();
    }

    private static void stopMovement(Minecraft client) {
        client.options.keyUp.setDown(false);
        client.options.keySprint.setDown(false);
    }

    private void releaseControls(Minecraft client) {
        visuals.clear(client.level);
        stopMovement(client);
        client.options.keyJump.setDown(false);
        client.options.keyUse.setDown(false);
        eating = false;
    }
}
