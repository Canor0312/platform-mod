package com.shiguang.platform;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class PlatformConfig {
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir()
            .resolve("platform").resolve("allowed_blocks.txt");

    private static final List<String> DEFAULT_BLOCKS = List.of(
            "minecraft:stone",
            "minecraft:smooth_stone",
            "minecraft:cobblestone",
            "minecraft:sandstone",
            "minecraft:smooth_sandstone",
            "minecraft:stone_bricks",
            "minecraft:cracked_stone_bricks",
            "minecraft:mossy_stone_bricks",
            "minecraft:deepslate_bricks",
            "minecraft:polished_deepslate",
            "minecraft:deepslate_tiles",
            "minecraft:white_concrete",
            "minecraft:orange_concrete",
            "minecraft:magenta_concrete",
            "minecraft:light_blue_concrete",
            "minecraft:yellow_concrete",
            "minecraft:lime_concrete",
            "minecraft:pink_concrete",
            "minecraft:gray_concrete",
            "minecraft:light_gray_concrete",
            "minecraft:cyan_concrete",
            "minecraft:purple_concrete",
            "minecraft:blue_concrete",
            "minecraft:brown_concrete",
            "minecraft:green_concrete",
            "minecraft:red_concrete",
            "minecraft:black_concrete"
    );

    private static final Set<String> ALLOWED_IDS = new LinkedHashSet<>();

    private PlatformConfig() {}

    public static void load() {
        ALLOWED_IDS.clear();
        try {
            if (!Files.exists(CONFIG_PATH)) {
                Files.createDirectories(CONFIG_PATH.getParent());
                String header = "# 工業平台生成器允許自訂的原版方塊清單（每行一個方塊 ID，# 開頭為註解）\n";
                Files.writeString(CONFIG_PATH, header + String.join("\n", DEFAULT_BLOCKS) + "\n", StandardCharsets.UTF_8);
            }
            for (String raw : Files.readAllLines(CONFIG_PATH, StandardCharsets.UTF_8)) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                ALLOWED_IDS.add(line);
            }
        } catch (IOException e) {
            PlatformMod.LOGGER.error("Failed to load platform allowed_blocks.txt", e);
            ALLOWED_IDS.addAll(DEFAULT_BLOCKS);
        }
    }

    public static boolean isAllowed(Block block) {
        if (block == null || block == Blocks.AIR) return false;
        Identifier id = BuiltInRegistries.BLOCK.getKey(block);
        return ALLOWED_IDS.contains(id.toString());
    }

    public static Block resolveBlock(String idStr, Block fallback) {
        try {
            Identifier id = Identifier.parse(idStr);
            if (BuiltInRegistries.BLOCK.containsKey(id)) {
                Block b = BuiltInRegistries.BLOCK.getValue(id);
                if (b != Blocks.AIR) return b;
            }
        } catch (Exception ignored) {}
        return fallback;
    }

    public static Set<String> getAllowedIds() {
        return Set.copyOf(ALLOWED_IDS);
    }
}
