package pl.automobkiller.combat;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

/** Deterministic target scoring. Lower scores are preferred. */
public final class SmartCombatAI {
    private SmartCombatAI() {}

    public static double score(Player player, Mob mob) {
        double distance = player.distanceTo(mob);
        double verticalPenalty = Math.abs(mob.getY() - player.getY()) * 2.5;
        double threatBonus = mob instanceof Enemy ? 8.0 : 0.0;
        double creeperBonus = mob instanceof Creeper ? 5.0 : 0.0;
        double healthRatio = mob.getMaxHealth() <= 0 ? 1.0 : mob.getHealth() / mob.getMaxHealth();
        double finishBonus = (1.0 - Math.max(0.0, Math.min(1.0, healthRatio))) * 3.0;
        double closeThreatBonus = distance < 5.0 && mob instanceof Enemy ? 4.0 : 0.0;
        return distance + verticalPenalty - threatBonus - creeperBonus - finishBonus - closeThreatBonus;
    }
}
