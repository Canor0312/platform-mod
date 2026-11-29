package com.shiguang.platform;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class PlatformSettings {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path SETTINGS_PATH = FabricLoader.getInstance().getConfigDir()
            .resolve("platform").resolve("settings.json");

    public int cooldownSeconds = 60;
    public int maxActivePerPlayer = 1;
    public boolean bypassOp = true;

    // Default item currency settings (decoupled from any external economy mod)
    public String baseItem = "minecraft:diamond";
    public String compressedItem = "minecraft:diamond_block";
    public int compressedRatio = 9;
    public int cost1x1 = 64;
    public int cost3x3 = 576;

    public static PlatformSettings load() {
        if (!Files.exists(SETTINGS_PATH)) {
            PlatformSettings defaults = new PlatformSettings();
            defaults.save();
            return defaults;
        }
        try {
            String json = Files.readString(SETTINGS_PATH, StandardCharsets.UTF_8);
            PlatformSettings loaded = GSON.fromJson(json, PlatformSettings.class);
            if (loaded != null) return loaded;
        } catch (Exception e) {
            PlatformMod.LOGGER.error("Failed to load platform settings.json", e);
        }
        return new PlatformSettings();
    }

    public void save() {
        try {
            Files.createDirectories(SETTINGS_PATH.getParent());
            Files.writeString(SETTINGS_PATH, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            PlatformMod.LOGGER.error("Failed to save platform settings.json", e);
        }
    }
}
