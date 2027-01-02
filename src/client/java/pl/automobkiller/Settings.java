package pl.automobkiller;

import net.fabricmc.loader.api.FabricLoader;

import java.io.*;
import java.nio.file.*;
import java.util.Properties;

final class Settings {

    static int healHearts, fightHearts, eatAt, searchRange;
    static boolean autoEat, retreat, hostileOnly, creepers, wander, sprint, smoothCamera;
    static boolean targetEsp, targetHealth, distanceDisplay, mobMemory, smartCombat;

    private static final Path FILE =
            FabricLoader.getInstance().getConfigDir().resolve("automobkiller.properties");

    static {
        defaults();
    }

    static void defaults() {
        healHearts = 6;
        fightHearts = 8;
        eatAt = 14;
        searchRange = 96;
        autoEat = true;
        retreat = false;
        hostileOnly = true;
        creepers = true;
        wander = true;
        sprint = true;
        smoothCamera = true;
        targetEsp = true;
        targetHealth = true;
        distanceDisplay = true;
        mobMemory = true;
        smartCombat = true;
    }

    static void load() {
        if (!Files.exists(FILE)) return;
        Properties p = new Properties();
        try (Reader reader = Files.newBufferedReader(FILE)) {
            p.load(reader);
            healHearts = number(p, "healHearts", healHearts);
            fightHearts = number(p, "fightHearts", fightHearts);
            eatAt = number(p, "eatAt", eatAt);
            searchRange = number(p, "searchRange", searchRange);
            autoEat = flag(p, "autoEat", autoEat);
            retreat = flag(p, "retreat", retreat);
            hostileOnly = flag(p, "hostileOnly", hostileOnly);
            creepers = flag(p, "creepers", creepers);
            wander = flag(p, "wander", wander);
            sprint = flag(p, "sprint", sprint);
            smoothCamera = flag(p, "smoothCamera", smoothCamera);
            targetEsp = flag(p, "targetEsp", targetEsp);
            targetHealth = flag(p, "targetHealth", targetHealth);
            distanceDisplay = flag(p, "distanceDisplay", distanceDisplay);
            mobMemory = flag(p, "mobMemory", mobMemory);
            smartCombat = flag(p, "smartCombat", smartCombat);
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("AutoMobKiller: blad odczytu ustawien: " + e);
        }
    }

    static void save() {
        Properties p = new Properties();
        p.setProperty("healHearts", "" + healHearts);
        p.setProperty("fightHearts", "" + fightHearts);
        p.setProperty("eatAt", "" + eatAt);
        p.setProperty("searchRange", "" + searchRange);
        p.setProperty("autoEat", "" + autoEat);
        p.setProperty("retreat", "" + retreat);
        p.setProperty("hostileOnly", "" + hostileOnly);
        p.setProperty("creepers", "" + creepers);
        p.setProperty("wander", "" + wander);
        p.setProperty("sprint", "" + sprint);
        p.setProperty("smoothCamera", "" + smoothCamera);
        p.setProperty("targetEsp", "" + targetEsp);
        p.setProperty("targetHealth", "" + targetHealth);
        p.setProperty("distanceDisplay", "" + distanceDisplay);
        p.setProperty("mobMemory", "" + mobMemory);
        p.setProperty("smartCombat", "" + smartCombat);
        try (Writer writer = Files.newBufferedWriter(FILE)) {
            p.store(writer, "AutoMobKiller");
        } catch (IOException e) {
            System.err.println("AutoMobKiller: blad zapisu ustawien: " + e);
        }
    }

    private static int number(Properties p, String key, int fallback) {
        return Integer.parseInt(p.getProperty(key, "" + fallback));
    }

    private static boolean flag(Properties p, String key, boolean fallback) {
        return Boolean.parseBoolean(p.getProperty(key, "" + fallback));
    }
}
