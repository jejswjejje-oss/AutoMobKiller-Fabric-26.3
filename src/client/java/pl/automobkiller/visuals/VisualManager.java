package pl.automobkiller.visuals;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;

/** Applies the vanilla glowing outline locally and restores prior states on shutdown. */
public final class VisualManager {
    private final Map<Integer, Mob> tracked = new HashMap<>();
    private final Map<Integer, Boolean> previousGlow = new HashMap<>();

    public void tick(Level level, LocalPlayer player, boolean enabled, int range) {
        if (!enabled) {
            clear(level);
            return;
        }
        java.util.Set<Integer> current = new java.util.HashSet<>();
        for (Mob mob : level.getEntitiesOfClass(Mob.class,
                player.getBoundingBox().inflate(range), Mob::isAlive)) {
            if (!(mob instanceof Enemy)) continue;
            current.add(mob.getId());
            previousGlow.putIfAbsent(mob.getId(), mob.hasGlowingTag());
            tracked.put(mob.getId(), mob);
            mob.setGlowingTag(true);
        }
        var iterator = tracked.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, Mob> entry = iterator.next();
            if (!current.contains(entry.getKey())) {
                Boolean old = previousGlow.remove(entry.getKey());
                if (old != null) entry.getValue().setGlowingTag(old);
                iterator.remove();
            }
        }
    }

    public void clear(Level level) {
        for (Map.Entry<Integer, Mob> entry : tracked.entrySet()) {
            Mob mob = entry.getValue();
            Boolean old = previousGlow.get(entry.getKey());
            if (mob != null && old != null) mob.setGlowingTag(old);
        }
        tracked.clear();
        previousGlow.clear();
    }
}
