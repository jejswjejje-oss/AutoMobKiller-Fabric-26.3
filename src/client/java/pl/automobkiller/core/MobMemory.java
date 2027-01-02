package pl.automobkiller.core;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Client-side short-term memory of mobs seen by the local player. */
public final class MobMemory {
    private static final long FORGET_AFTER_TICKS = 20L * 60L;
    private final Map<UUID, Entry> entries = new HashMap<>();

    public record Entry(UUID uuid, int entityId, String name, BlockPos lastPosition,
                        float health, float maxHealth, long lastSeenTick) {}

    public void observe(Mob mob, long tick) {
        entries.put(mob.getUUID(), new Entry(mob.getUUID(), mob.getId(),
                mob.getName().getString(), mob.blockPosition().immutable(),
                mob.getHealth(), mob.getMaxHealth(), tick));
    }

    public void observeNearby(Level level, Iterable<Mob> mobs, long tick) {
        for (Mob mob : mobs) {
            if (mob.isAlive()) observe(mob, tick);
        }
        entries.values().removeIf(entry -> tick - entry.lastSeenTick() > FORGET_AFTER_TICKS);
    }

    public Optional<Entry> find(UUID uuid) {
        return Optional.ofNullable(entries.get(uuid));
    }

    public int size() { return entries.size(); }

    public void clear() { entries.clear(); }
}
