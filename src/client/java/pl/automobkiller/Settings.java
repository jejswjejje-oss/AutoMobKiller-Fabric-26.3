package pl.automobkiller;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class SettingsScreen extends Screen {

    private static int tab;
    private int row;

    SettingsScreen() {
        super(Component.literal("AutoMobKiller"));
    }

    @Override
    protected void init() {
        row = 0;
        String[] tabs = {"Walka", "Jedzenie", "Ruch"};
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            button((tab == i ? "> " + tabs[i] + " <" : tabs[i]),
                    width / 2 - 154 + i * 104, 16, 100, () -> tab = index);
        }

        if (tab == 0) {
            option("Cele: " + (Settings.hostileOnly ? "tylko wrogie" : "wszystkie"),
                    () -> Settings.hostileOnly = !Settings.hostileOnly);
            option("Atakuj creepery: " + onOff(Settings.creepers),
                    () -> Settings.creepers = !Settings.creepers);
            option("Ucieczka przy leczeniu: " + onOff(Settings.retreat),
                    () -> Settings.retreat = !Settings.retreat);
            number("Zasieg: " + Settings.searchRange,
                    () -> Settings.searchRange = Math.max(32, Settings.searchRange - 16),
                    () -> Settings.searchRange = Math.min(128, Settings.searchRange + 16));
        } else if (tab == 1) {
            option("Auto jedzenie: " + onOff(Settings.autoEat),
                    () -> Settings.autoEat = !Settings.autoEat);
            number("Jedz przy glodzie: " + Settings.eatAt,
                    () -> Settings.eatAt = Math.max(6, Settings.eatAt - 2),
                    () -> Settings.eatAt = Math.min(18, Settings.eatAt + 2));
            number("Lecz przy: " + Settings.healHearts + " serc",
                    () -> Settings.healHearts = Math.max(2, Settings.healHearts - 1),
                    () -> {
                        Settings.healHearts = Math.min(9, Settings.healHearts + 1);
                        Settings.fightHearts = Math.max(Settings.fightHearts, Settings.healHearts + 1);
                    });
            number("Wroc od: " + Settings.fightHearts + " serc",
                    () -> Settings.fightHearts =
                            Math.max(Settings.healHearts + 1, Settings.fightHearts - 1),
                    () -> Settings.fightHearts = Math.min(10, Settings.fightHearts + 1));
        } else {
            option("Szukanie po mapie: " + onOff(Settings.wander),
                    () -> Settings.wander = !Settings.wander);
            option("Sprint: " + onOff(Settings.sprint),
                    () -> Settings.sprint = !Settings.sprint);
            option("Plynna kamera (single): " + onOff(Settings.smoothCamera),
                    () -> Settings.smoothCamera = !Settings.smoothCamera);
        }

        button("Domyslne", width / 2 - 154, 160, 150, Settings::defaults);
        button("Gotowe", width / 2 + 4, 160, 150, this::onClose);
    }

    private void option(String label, Runnable change) {
        button(label, width / 2 - 100, 46 + row++ * 24, 200, change);
    }

    private void number(String label, Runnable less, Runnable more) {
        int y = 46 + row++ * 24;
        button("-", width / 2 - 100, y, 24, less);
        button(label, width / 2 - 72, y, 144, () -> {});
        button("+", width / 2 + 76, y, 24, more);
    }

    private void button(String label, int x, int y, int w, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            action.run();
            if (minecraft.gui.screen() == this) rebuildWidgets();
        }).bounds(x, y, w, 20).build());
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
