package com.shiguang.platform;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PlatformHistory {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path BASE_DIR = FabricLoader.getInstance().getConfigDir().resolve("platform");
    private static final Path HISTORY_PATH = BASE_DIR.resolve("history.json");
    private static final Path BACKUP_DIR = BASE_DIR.resolve("backups");
    private static final int MAX_BACKUPS = 50;

    public static class HistoryEntry {
        public int id;
        public String playerName;
        public String playerUuid;
        public long timestamp;
        public String dimension;
        public int coreX, coreY, coreZ;
        public int minX, maxX, minY, maxY, minZ, maxZ;
        public String patternId;
        public boolean size3x3;
        public boolean clearAbove;
        public boolean fillBelow;
        public String mainBlock;
        public String borderBlock;
        public boolean restored;
        public boolean backupAvailable;
        public String backupFile;
    }

    private final List<HistoryEntry> entries = Collections.synchronizedList(new ArrayList<>());
    private int nextId = 1;

    public PlatformHistory() {
        load();
    }

    public synchronized HistoryEntry createSnapshot(ServerLevel level, BlockPos corePos, PlatformData data, ServerPlayer player,
                                                    int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        int id = nextId++;
        String fileName = "backup_" + id + ".nbt.gz";

        HistoryEntry entry = new HistoryEntry();
        entry.id = id;
        entry.playerName = player.getName().getString();
        entry.playerUuid = player.getUUID().toString();
        entry.timestamp = System.currentTimeMillis();
        entry.dimension = level.dimension().identifier().toString();
        entry.coreX = corePos.getX();
        entry.coreY = corePos.getY();
        entry.coreZ = corePos.getZ();
        entry.minX = minX;
        entry.maxX = maxX;
        entry.minY = minY;
        entry.maxY = maxY;
        entry.minZ = minZ;
        entry.maxZ = maxZ;
        entry.patternId = data.patternId;
        entry.size3x3 = data.size3x3;
        entry.clearAbove = data.clearAbove;
        entry.fillBelow = data.fillBelow;
        entry.mainBlock = data.mainBlock;
        entry.borderBlock = data.borderBlock;
        entry.restored = false;
        entry.backupFile = fileName;
        entry.backupAvailable = saveSnapshotNbt(level, BACKUP_DIR.resolve(fileName), minX, maxX, minY, maxY, minZ, maxZ);

        entries.add(entry);
        pruneOldBackups();
        save();
        return entry;
    }

    private boolean saveSnapshotNbt(ServerLevel level, Path file, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        try {
            Files.createDirectories(file.getParent());
            int dx = maxX - minX + 1;
            int dy = maxY - minY + 1;
            int dz = maxZ - minZ + 1;
            int[] indices = new int[dx * dy * dz];

            List<BlockState> palette = new ArrayList<>();
            Map<BlockState, Integer> paletteIndex = new HashMap<>();
            ListTag beList = new ListTag();
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

            int idx = 0;
            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        cursor.set(x, y, z);
                        BlockState state = level.getBlockState(cursor);
                        Integer pIdx = paletteIndex.get(state);
                        if (pIdx == null) {
                            pIdx = palette.size();
                            palette.add(state);
                            paletteIndex.put(state, pIdx);
                        }
                        indices[idx++] = pIdx;

                        if (state.hasBlockEntity()) {
                            BlockEntity be = level.getBlockEntity(cursor);
                            if (be != null) {
                                CompoundTag beTag = be.saveWithFullMetadata(level.registryAccess());
                                CompoundTag wrap = new CompoundTag();
                                wrap.putInt("x", x);
                                wrap.putInt("y", y);
                                wrap.putInt("z", z);
                                wrap.put("nbt", beTag);
                                beList.add(wrap);
                            }
                        }
                    }
                }
            }

            ListTag paletteList = new ListTag();
            for (BlockState s : palette) {
                Tag encoded = BlockState.CODEC.encodeStart(NbtOps.INSTANCE, s).getOrThrow();
                paletteList.add(encoded);
            }

            CompoundTag root = new CompoundTag();
            root.put("palette", paletteList);
            root.put("indices", new IntArrayTag(indices));
            root.put("blockEntities", beList);

            NbtIo.writeCompressed(root, file);
            return true;
        } catch (Exception e) {
            PlatformMod.LOGGER.error("Failed to save platform snapshot {}", file, e);
            return false;
        }
    }

    public synchronized boolean restore(MinecraftServer server, int id, StringBuilder errorOut) {
        HistoryEntry entry = getById(id);
        if (entry == null) {
            errorOut.append("找不到編號 #").append(id).append(" 的生成紀錄。");
            return false;
        }
        if (entry.restored) {
            errorOut.append("紀錄 #").append(id).append(" 已經復原過了。");
            return false;
        }
        if (!entry.backupAvailable || entry.backupFile == null) {
            errorOut.append("紀錄 #").append(id).append(" 的快照備份已過期或不存在。");
            return false;
        }

        Path file = BACKUP_DIR.resolve(entry.backupFile);
        if (!Files.exists(file)) {
            entry.backupAvailable = false;
            save();
            errorOut.append("找不到備份檔案：").append(entry.backupFile);
            return false;
        }

        ServerLevel level = null;
        Identifier dimId = Identifier.tryParse(entry.dimension);
        for (ServerLevel sl : server.getAllLevels()) {
            if (sl.dimension().identifier().equals(dimId)) {
                level = sl;
                break;
            }
        }
        if (level == null) {
            errorOut.append("找不到維度：").append(entry.dimension);
            return false;
        }

        try {
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            ListTag paletteList = root.getListOrEmpty("palette");
            List<BlockState> palette = new ArrayList<>(paletteList.size());
            for (Tag t : paletteList) {
                BlockState s = BlockState.CODEC.parse(NbtOps.INSTANCE, t).result().orElse(Blocks.AIR.defaultBlockState());
                palette.add(s);
            }

            int[] indices = root.getIntArray("indices").orElse(new int[0]);
            int dx = entry.maxX - entry.minX + 1;
            int dy = entry.maxY - entry.minY + 1;
            int dz = entry.maxZ - entry.minZ + 1;
            if (indices.length != dx * dy * dz) {
                errorOut.append("備份資料尺寸不符，無法復原。");
                return false;
            }

            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            int idx = 0;
            for (int x = entry.minX; x <= entry.maxX; x++) {
                for (int y = entry.minY; y <= entry.maxY; y++) {
                    for (int z = entry.minZ; z <= entry.maxZ; z++) {
                        int pIdx = indices[idx++];
                        BlockState state = (pIdx >= 0 && pIdx < palette.size()) ? palette.get(pIdx) : Blocks.AIR.defaultBlockState();
                        cursor.set(x, y, z);
                        level.setBlock(cursor, state, 2);
                    }
                }
            }

            ListTag beList = root.getListOrEmpty("blockEntities");
            for (Tag t : beList) {
                if (!(t instanceof CompoundTag wrap)) continue;
                int x = wrap.getIntOr("x", 0);
                int y = wrap.getIntOr("y", 0);
                int z = wrap.getIntOr("z", 0);
                CompoundTag beTag = wrap.getCompoundOrEmpty("nbt");
                BlockPos bPos = new BlockPos(x, y, z);
                BlockEntity be = level.getBlockEntity(bPos);
                if (be != null) {
                    try (ProblemReporter.ScopedCollector collector = new ProblemReporter.ScopedCollector(PlatformMod.LOGGER)) {
                        be.loadWithComponents(TagValueInput.create(collector, level.registryAccess(), beTag));
                        be.setChanged();
                    }
                }
            }

            // Restore the platform generator block metadata + visual if lodestone is back at corePos
            BlockPos corePos = new BlockPos(entry.coreX, entry.coreY, entry.coreZ);
            if (level.getBlockState(corePos).is(Blocks.LODESTONE)) {
                PlatformData restoredData = new PlatformData();
                restoredData.patternId = entry.patternId;
                restoredData.size3x3 = entry.size3x3;
                restoredData.clearAbove = entry.clearAbove;
                restoredData.fillBelow = entry.fillBelow;
                restoredData.mainBlock = entry.mainBlock;
                restoredData.borderBlock = entry.borderBlock;
                restoredData.ownerUuid = entry.playerUuid;
                PlatformMod.PLATFORMS.putAt(level, corePos, restoredData);
                PlatformMod.spawnCoreVisual(level, corePos);
            }

            entry.restored = true;
            save();
            return true;
        } catch (Exception e) {
            PlatformMod.LOGGER.error("Failed to restore platform #{}", id, e);
            errorOut.append("復原過程發生錯誤：").append(e.getMessage());
            return false;
        }
    }

    public synchronized HistoryEntry getById(int id) {
        for (HistoryEntry e : entries) {
            if (e.id == id) return e;
        }
        return null;
    }

    public synchronized List<HistoryEntry> listRecent(String playerFilter) {
        List<HistoryEntry> list = new ArrayList<>();
        for (int i = entries.size() - 1; i >= 0; i--) {
            HistoryEntry e = entries.get(i);
            if (playerFilter == null || playerFilter.isEmpty() || e.playerName.equalsIgnoreCase(playerFilter)) {
                list.add(e);
            }
        }
        return list;
    }

    public synchronized List<HistoryEntry> findNear(ServerLevel level, BlockPos pos, int margin) {
        String dim = level.dimension().identifier().toString();
        List<HistoryEntry> list = new ArrayList<>();
        for (int i = entries.size() - 1; i >= 0; i--) {
            HistoryEntry e = entries.get(i);
            if (!e.dimension.equals(dim)) continue;
            if (pos.getX() >= e.minX - margin && pos.getX() <= e.maxX + margin
                    && pos.getZ() >= e.minZ - margin && pos.getZ() <= e.maxZ + margin
                    && pos.getY() >= e.minY - margin && pos.getY() <= e.maxY + margin) {
                list.add(e);
            }
        }
        return list;
    }

    private void pruneOldBackups() {
        List<HistoryEntry> withBackup = new ArrayList<>();
        for (HistoryEntry e : entries) {
            if (e.backupAvailable) withBackup.add(e);
        }
        while (withBackup.size() > MAX_BACKUPS) {
            HistoryEntry oldest = withBackup.remove(0);
            oldest.backupAvailable = false;
            if (oldest.backupFile != null) {
                try {
                    Files.deleteIfExists(BACKUP_DIR.resolve(oldest.backupFile));
                } catch (IOException ignored) {}
            }
        }
    }

    public synchronized void load() {
        if (!Files.exists(HISTORY_PATH)) return;
        try {
            String json = Files.readString(HISTORY_PATH, StandardCharsets.UTF_8);
            Type type = new TypeToken<List<HistoryEntry>>() {}.getType();
            List<HistoryEntry> loaded = GSON.fromJson(json, type);
            if (loaded != null) {
                entries.clear();
                entries.addAll(loaded);
                int maxId = 0;
                for (HistoryEntry e : entries) {
                    if (e.id > maxId) maxId = e.id;
                }
                nextId = maxId + 1;
            }
        } catch (Exception e) {
            PlatformMod.LOGGER.error("Failed to load history.json", e);
        }
    }

    public synchronized void save() {
        try {
            Files.createDirectories(HISTORY_PATH.getParent());
            Files.writeString(HISTORY_PATH, GSON.toJson(entries), StandardCharsets.UTF_8);
        } catch (IOException e) {
            PlatformMod.LOGGER.error("Failed to save history.json", e);
        }
    }
}
