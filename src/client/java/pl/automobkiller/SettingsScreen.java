package pl.automobkiller;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

final class SettingsScreen extends Screen {

    private int row;

    SettingsScreen() {
        super(Component.literal("AutoMobKiller"));
    }

    @Override
    protected void init() {
        row = 0;

        option(() -> "Lecz przy: " + Settings.healHearts + " serc", () -> {
            Settings.healHearts = Settings.healHearts >= 9 ? 2 : Settings.healHearts + 1;
            Settings.fightHearts = Math.max(Settings.fightHearts, Settings.healHearts + 1);
        });
        option(() -> "Walcz od: " + Settings.fightHearts + " serc", () ->
                Settings.fightHearts = Settings.fightHearts >= 10
                        ? Settings.healHearts + 1 : Settings.fightHearts + 1);
        option(() -> "Jedz przy glodzie: " + Settings.eatAt, () ->
                Settings.eatAt = Settings.eatAt >= 18 ? 6 : Settings.eatAt + 2);
        option(() -> "Zasieg szukania: " + Settings.searchRange, () ->
                Settings.searchRange = Settings.searchRange >= 128 ? 32 : Settings.searchRange + 16);
        option(() -> "Auto jedzenie: " + onOff(Settings.autoEat), () ->
                Settings.autoEat = !Settings.autoEat);
        option(() -> "Cele: " + (Settings.hostileOnly ? "tylko wrogie" : "wszystkie moby"), () ->
                Settings.hostileOnly = !Settings.hostileOnly);
        option(() -> "Spacerowanie: " + onOff(Settings.wander), () ->
                Settings.wander = !Settings.wander);
        option(() -> "Sprint: " + onOff(Settings.sprint), () ->
                Settings.sprint = !Settings.sprint);
        option(() -> "Plynna kamera (single): " + onOff(Settings.smoothCamera), () ->
                Settings.smoothCamera = !Settings.smoothCamera);
        option(() -> "Target ESP przez sciany: " + onOff(Settings.targetEsp), () ->
                Settings.targetEsp = !Settings.targetEsp);
        option(() -> "Target Health: " + onOff(Settings.targetHealth), () ->
                Settings.targetHealth = !Settings.targetHealth);
        option(() -> "Distance Display: " + onOff(Settings.distanceDisplay), () ->
                Settings.distanceDisplay = !Settings.distanceDisplay);
        option(() -> "Mob Memory: " + onOff(Settings.mobMemory), () ->
                Settings.mobMemory = !Settings.mobMemory);
        option(() -> "Smart Combat AI: " + onOff(Settings.smartCombat), () ->
                Settings.smartCombat = !Settings.smartCombat);

        addRenderableWidget(Button.builder(Component.literal("Gotowe"), b -> onClose())
                .bounds(width / 2 - 100, 30 + row * 22 + 6, 200, 20)
                .build());
    }

    private void option(Supplier<String> label, Runnable change) {
        addRenderableWidget(Button.builder(Component.literal(label.get()), button -> {
            change.run();
            // Odswiez wszystkie napisy, bo ustawienia serc zaleza od siebie
            rebuildWidgets();
        }).bounds(width / 2 - 100, 12 + row++ * 22, 200, 20).build());
    }

    private static String onOff(boolean value) {
        return value ? "TAK" : "NIE";
    }

    @Override
    public void removed() {
        Settings.save();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
