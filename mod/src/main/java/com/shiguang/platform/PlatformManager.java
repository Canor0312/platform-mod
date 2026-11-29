package com.shiguang.platform;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class PlatformManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path SAVE_PATH = FabricLoader.getInstance().getConfigDir()
            .resolve("platform").resolve("platforms.json");

    private final Map<String, PlatformData> platforms = new ConcurrentHashMap<>();

    public PlatformManager() {
        load();
    }

    public static String key(Level level, BlockPos pos) {
        return level.dimension().identifier() + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    public PlatformData getAt(Level level, BlockPos pos) {
        return platforms.get(key(level, pos));
    }

    public void putAt(Level level, BlockPos pos, PlatformData data) {
        platforms.put(key(level, pos), data);
        save();
    }

    public PlatformData removeAt(Level level, BlockPos pos) {
        PlatformData removed = platforms.remove(key(level, pos));
        if (removed != null) save();
        return removed;
    }

    public Map<String, PlatformData> all() {
        return platforms;
    }

    public int countByOwner(String ownerUuid) {
        if (ownerUuid == null || ownerUuid.isEmpty()) return 0;
        int count = 0;
        for (PlatformData d : platforms.values()) {
            if (ownerUuid.equals(d.ownerUuid)) count++;
        }
        return count;
    }

    public void load() {
        if (!Files.exists(SAVE_PATH)) return;
        try {
            String json = Files.readString(SAVE_PATH, StandardCharsets.UTF_8);
            Type type = new TypeToken<Map<String, PlatformData>>() {}.getType();
            Map<String, PlatformData> loaded = GSON.fromJson(json, type);
            if (loaded != null) {
                platforms.clear();
                platforms.putAll(loaded);
            }
        } catch (Exception e) {
            PlatformMod.LOGGER.error("Failed to load platforms.json", e);
        }
    }

    public void save() {
        try {
            Files.createDirectories(SAVE_PATH.getParent());
            Files.writeString(SAVE_PATH, GSON.toJson(platforms), StandardCharsets.UTF_8);
        } catch (IOException e) {
            PlatformMod.LOGGER.error("Failed to save platforms.json", e);
        }
    }
}
