# AutoMobKiller — Fabric 26.3

Client-side Fabric mod prototype. Press **P** to toggle.

## Build
- Install JDK 25.
- From this directory run `gradle build` (Gradle 9.6 recommended for Minecraft 26.3 / Loom 1.17).
- The jar should be produced in `build/libs/`.
- Install Fabric Loader 0.19.5+ for Minecraft 26.3 and put the jar in `.minecraft/mods/`.
- Install Fabric API for 26.3 as well.

## Behaviour
- Looks for the nearest `Mob` within 16 blocks.
- Turns toward it and walks directly forward; attacks when within 3 blocks.
- At 6 hunger points or less, holds the normal use-item input if edible food is in the main hand.
- Press **P** again to stop.

## Important limitations
This is a starter implementation and has **not been compiled or tested against a live 26.3 client** in this environment. Minecraft 26.3 introduced major mapping/input changes, so some method or field names may need adjustment against the exact Fabric 26.3 development mappings. Movement is direct rather than pathfinding: walls, cliffs, water and obstacles can stop it. It does not bypass server anti-cheat or server rules. Use only where automation is permitted.
