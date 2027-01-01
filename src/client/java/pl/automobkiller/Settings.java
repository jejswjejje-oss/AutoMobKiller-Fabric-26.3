package pl.automobkiller;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

final class Settings {

    static int healHearts = 6;
    static int fightHearts = 8;
    static int eatAt = 14;
    static int searchRange = 96;
    static boolean autoEat = true;
    static boolean hostileOnly = true;
    static boolean wander = true;
    static boolean sprint = true;
    static boolean smoothCamera = true;

    private static final Path FILE =
            FabricLoader.getInstance().getConfigDir().resolve("automobkiller.properties");

    static void load() {
        if (!Files.exists(FILE)) {
            return;
        }
        Properties p = new Properties();
        try (Reader reader = Files.newBufferedReader(FILE)) {
            p.load(reader);
            healHearts = number(p, "healHearts", healHearts);
            fightHearts = number(p, "fightHearts", fightHearts);
            eatAt = number(p, "eatAt", eatAt);
            searchRange = number(p, "searchRange", searchRange);
            autoEat = flag(p, "autoEat", autoEat);
            hostileOnly = flag(p, "hostileOnly", hostileOnly);
            wander = flag(p, "wander", wander);
            sprint = flag(p, "sprint", sprint);
            smoothCamera = flag(p, "smoothCamera", smoothCamera);
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("AutoMobKiller: nie mozna wczytac ustawien: " + e);
        }
    }

    static void save() {
        Properties p = new Properties();
        p.setProperty("healHearts", String.valueOf(healHearts));
        p.setProperty("fightHearts", String.valueOf(fightHearts));
        p.setProperty("eatAt", String.valueOf(eatAt));
        p.setProperty("searchRange", String.valueOf(searchRange));
        p.setProperty("autoEat", String.valueOf(autoEat));
        p.setProperty("hostileOnly", String.valueOf(hostileOnly));
        p.setProperty("wander", String.valueOf(wander));
        p.setProperty("sprint", String.valueOf(sprint));
        p.setProperty("smoothCamera", String.valueOf(smoothCamera));

        try (Writer writer = Files.newBufferedWriter(FILE)) {
            p.store(writer, "AutoMobKiller");
        } catch (IOException e) {
            System.err.println("AutoMobKiller: nie mozna zapisac ustawien: " + e);
        }
    }

    private static int number(Properties p, String key, int fallback) {
        return Integer.parseInt(p.getProperty(key, String.valueOf(fallback)));
    }

    private static boolean flag(Properties p, String key, boolean fallback) {
        return Boolean.parseBoolean(p.getProperty(key, String.valueOf(fallback)));
    }
}
