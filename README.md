# AutoMobKiller 2.0 — Fabric 26.3

Client-side Minecraft mod for Fabric 26.3 / Java 25.

## Features

- Existing AutoMobKiller movement, navigation, eating, retreat and attack logic retained.
- Modular client packages for combat, memory and visuals.
- SmartCombatAI target scoring (distance, vertical separation, hostile threat, creeper threat and remaining health).
- MobMemory stores UUID, entity id, name, last block position, health and last-seen tick for up to 60 seconds.
- Target ESP uses Minecraft's native glowing tag on hostile mobs, visible through walls. Previous local glowing-tag state is restored when ESP is disabled.
- Target Health and Distance Display are shown in the action-bar target status.
- Settings are persisted in `config/automobkiller.properties`.

## Controls

- `P`: enable / disable AutoMobKiller.
- `O`: open settings.

## Build

Use JDK 25 and Gradle 9.6.0 or a compatible Gradle installation. Run:

```bash
gradle build
```

The jar is produced in `build/libs/`.

## Notes

The ESP and status display are client-side only. MobMemory is an in-memory cache and is cleared when the module resets or the client session changes. The supplied environment used for this edit did not include JDK 25 or a Gradle executable, so a local compile/test could not be run here; compile against the exact Fabric 26.3 dependency set before distributing.
