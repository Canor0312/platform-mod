package com.shiguang.platform;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.math.Transformation;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PlatformMod implements ModInitializer {
    public static final String MOD_ID = "platform";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static PlatformManager PLATFORMS;
    public static PlatformHistory HISTORY;
    public static PlatformSettings SETTINGS;
    private static PlatformCostProvider COST_PROVIDER;
    private static boolean customCostProvider = false;
    private static long tickCount = 0;

    private record PendingPlace(ResourceKey<Level> dim, BlockPos pos, String ownerUuid) {}
    private static final Map<PendingPlace, Integer> PENDING_PLACES = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> HISTORY_PREVIEWS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_GENERATE_MS = new ConcurrentHashMap<>();

    private static final DustParticleOptions ORANGE_BARRIER_DUST = new DustParticleOptions(0xFF7700, 1.5f);

    @Override
    public void onInitialize() {
        PlatformConfig.load();
        SETTINGS = PlatformSettings.load();
        COST_PROVIDER = new ItemCurrencyCostProvider(SETTINGS);
        PLATFORMS = new PlatformManager();
        HISTORY = new PlatformHistory();

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            var book = handler.player.getRecipeBook();
            boolean added = false;
            for (var holder : server.getRecipeManager().getRecipes()) {
                if (holder.id().identifier().getNamespace().equals(MOD_ID) && !book.contains(holder.id())) {
                    book.add(holder.id());
                    added = true;
                }
            }
            if (added) {
                book.sendInitialRecipeBook(handler.player);
            }
        });

        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClientSide() || hand != InteractionHand.MAIN_HAND) {
                return InteractionResult.PASS;
            }
            BlockPos clicked = hitResult.getBlockPos();
            BlockState clickedState = world.getBlockState(clicked);

            PlatformData existing = PLATFORMS.getAt(world, clicked);
            if (existing != null && !player.isShiftKeyDown() && player instanceof ServerPlayer sp) {
                PlatformGui.openMain(sp, sp.level(), clicked, existing);
                return InteractionResult.SUCCESS;
            }

            ItemStack held = player.getItemInHand(hand);
            CustomData cd = held.get(DataComponents.CUSTOM_DATA);
            if (cd != null && held.is(Items.LODESTONE) && cd.copyTag().getBooleanOr("sg_platform_core", false)) {
                if (player instanceof ServerPlayer sp && !isBypassOp(sp)) {
                    int active = PLATFORMS.countByOwner(sp.getUUID().toString());
                    if (active >= SETTINGS.maxActivePerPlayer) {
                        sp.sendOverlayMessage(Component.literal("§c【平台】每位玩家最多只能同時存在 " + SETTINGS.maxActivePerPlayer + " 個平台生成器！請先使用或破壞舊的。"));
                        return InteractionResult.FAIL;
                    }
                }
                BlockPos placePos = clickedState.canBeReplaced()
                        ? clicked
                        : clicked.relative(hitResult.getDirection());
                PENDING_PLACES.put(new PendingPlace(world.dimension(), placePos.immutable(), player.getUUID().toString()), 5);
            }
            return InteractionResult.PASS;
        });

        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (world.isClientSide()) return true;
            PlatformData data = PLATFORMS.getAt(world, pos);
            if (data == null) return true;

            PLATFORMS.removeAt(world, pos);
            if (world instanceof ServerLevel sl) {
                removeCoreVisual(sl, pos);
            }
            world.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            if (!player.isCreative()) {
                world.addFreshEntity(new ItemEntity(world, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, createPlatformCoreItem()));
            }
            return false;
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            tickCount++;
            processPendingPlaces(server);
            if (tickCount % 6 == 0) {
                renderPreviews(server);
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(Commands.literal("platform")
                    .requires(src -> src.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER))
                    .then(Commands.literal("give")
                            .executes(ctx -> {
                                ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                sp.getInventory().placeItemBackInInventory(createPlatformCoreItem(), Prediction.SERVER_ONLY);
                                reply(ctx.getSource(), Component.literal("§6【平台】§e已發放平台生成器！"));
                                return 1;
                            }))
                    .then(Commands.literal("reload")
                            .executes(ctx -> {
                                PlatformConfig.load();
                                SETTINGS = PlatformSettings.load();
                                if (!customCostProvider) {
                                    COST_PROVIDER = new ItemCurrencyCostProvider(SETTINGS);
                                }
                                reply(ctx.getSource(), Component.literal("§6【平台】§a已重新載入設定與允許方塊清單（共 " + PlatformConfig.getAllowedIds().size() + " 種）。"));
                                return 1;
                            }))
                    .then(Commands.literal("history")
                            .executes(ctx -> sendHistoryPage(ctx.getSource(), null, 1))
                            .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                    .executes(ctx -> sendHistoryPage(ctx.getSource(), null, IntegerArgumentType.getInteger(ctx, "page"))))
                            .then(Commands.literal("player")
                                    .then(Commands.argument("name", StringArgumentType.word())
                                            .executes(ctx -> sendHistoryPage(ctx.getSource(), StringArgumentType.getString(ctx, "name"), 1))
                                            .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                                    .executes(ctx -> sendHistoryPage(ctx.getSource(),
                                                            StringArgumentType.getString(ctx, "name"),
                                                            IntegerArgumentType.getInteger(ctx, "page")))))))
                    .then(Commands.literal("near")
                            .executes(ctx -> {
                                ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                List<PlatformHistory.HistoryEntry> near = HISTORY.findNear(sp.level(), sp.blockPosition(), 16);
                                if (near.isEmpty()) {
                                    reply(ctx.getSource(), Component.literal("§6【平台】§7你目前位置附近 16 格內沒有任何平台生成紀錄。"));
                                    return 1;
                                }
                                reply(ctx.getSource(), Component.literal("§6§l✦ 附近平台生成紀錄（共 " + near.size() + " 筆）✦"));
                                int limit = Math.min(8, near.size());
                                for (int i = 0; i < limit; i++) {
                                    reply(ctx.getSource(), formatHistoryLine(near.get(i)));
                                }
                                return 1;
                            }))
                    .then(Commands.literal("preview")
                            .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                    .executes(ctx -> {
                                        int id = IntegerArgumentType.getInteger(ctx, "id");
                                        PlatformHistory.HistoryEntry entry = HISTORY.getById(id);
                                        if (entry == null) {
                                            reply(ctx.getSource(), Component.literal("§c【平台】找不到紀錄 #" + id));
                                            return 0;
                                        }
                                        HISTORY_PREVIEWS.put(id, tickCount + 20L * 20L);
                                        reply(ctx.getSource(), Component.literal("§6【平台】§e已亮出紀錄 #" + id + " 的影響範圍（持續 20 秒）。"));
                                        return 1;
                                    })))
                    .then(Commands.literal("restore")
                            .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                    .executes(ctx -> {
                                        int id = IntegerArgumentType.getInteger(ctx, "id");
                                        PlatformHistory.HistoryEntry entry = HISTORY.getById(id);
                                        if (entry == null) {
                                            reply(ctx.getSource(), Component.literal("§c【平台】找不到紀錄 #" + id));
                                            return 0;
                                        }
                                        if (entry.restored) {
                                            reply(ctx.getSource(), Component.literal("§c【平台】紀錄 #" + id + " 已經復原過了。"));
                                            return 0;
                                        }
                                        MutableComponent msg = Component.literal("§e【平台】確定要將紀錄 §6#" + id + "§e（" + entry.playerName + " @ " + entry.coreX + "," + entry.coreY + "," + entry.coreZ + "）復原為生成前狀態嗎？ ");
                                        msg.append(Component.literal("§a§l[✔ 確認復原]").withStyle(Style.EMPTY
                                                .withClickEvent(new ClickEvent.RunCommand("/platform restore " + id + " confirm"))
                                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("點擊立即還原區域內所有方塊")))));
                                        reply(ctx.getSource(), msg);
                                        return 1;
                                    })
                                    .then(Commands.literal("confirm")
                                            .executes(ctx -> {
                                                int id = IntegerArgumentType.getInteger(ctx, "id");
                                                StringBuilder err = new StringBuilder();
                                                boolean ok = HISTORY.restore(ctx.getSource().getServer(), id, err);
                                                if (!ok) {
                                                    reply(ctx.getSource(), Component.literal("§c【平台】復原失敗：" + err));
                                                    return 0;
                                                }
                                                HISTORY_PREVIEWS.remove(id);
                                                reply(ctx.getSource(), Component.literal("§6【平台】§a已成功復原紀錄 #" + id + " 的所有方塊與容器資料！"));
                                                return 1;
                                            })))));
        });

        LOGGER.info("Platform Mod initialized for Minecraft 26.3!");
    }

    private void processPendingPlaces(MinecraftServer server) {
        Iterator<Map.Entry<PendingPlace, Integer>> it = PENDING_PLACES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<PendingPlace, Integer> entry = it.next();
            PendingPlace pp = entry.getKey();
            ServerLevel level = server.getLevel(pp.dim());
            if (level != null && level.getBlockState(pp.pos()).is(Blocks.LODESTONE)) {
                PlatformData data = new PlatformData();
                data.ownerUuid = pp.ownerUuid();
                PLATFORMS.putAt(level, pp.pos(), data);
                spawnCoreVisual(level, pp.pos());
                it.remove();
            } else if (entry.getValue() <= 1) {
                it.remove();
            } else {
                entry.setValue(entry.getValue() - 1);
            }
        }
    }

    private void renderPreviews(MinecraftServer server) {
        for (Map.Entry<String, PlatformData> entry : PLATFORMS.all().entrySet()) {
            PlatformData data = entry.getValue();
            if (data.previewUntilTick <= tickCount) continue;

            String[] parts = entry.getKey().split("\\|");
            if (parts.length != 2) continue;
            Identifier dimId = Identifier.tryParse(parts[0]);
            if (dimId == null) continue;
            ServerLevel level = null;
            for (ServerLevel sl : server.getAllLevels()) {
                if (sl.dimension().identifier().equals(dimId)) {
                    level = sl;
                    break;
                }
            }
            if (level == null) continue;

            String[] xyz = parts[1].split(",");
            if (xyz.length != 3) continue;
            BlockPos pos = new BlockPos(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
            if (!level.isLoaded(pos)) continue;

            int[] bounds = computeBounds(pos, data.size3x3);
            double minX = bounds[0];
            double maxX = bounds[1] + 1.0;
            double minZ = bounds[2];
            double maxZ = bounds[3] + 1.0;
            double yBase = pos.getY() + 0.5;
            double yTop = data.clearAbove ? pos.getY() + 11.0 : pos.getY() + 1.0;
            double yBot = data.fillBelow ? pos.getY() - 5.0 : pos.getY();

            drawBoxOutline(level, minX, yBase, minZ, maxX, yBase, maxZ, 1.5);
            if (data.size3x3) {
                // Draw inner 3x3 chunk grid lines at yBase
                for (int i = 1; i <= 2; i++) {
                    double gx = minX + i * 16.0;
                    double gz = minZ + i * 16.0;
                    for (double z = minZ; z <= maxZ; z += 2.0) {
                        level.sendParticles(ORANGE_BARRIER_DUST, gx, yBase, z, 1, 0, 0, 0, 0);
                    }
                    for (double x = minX; x <= maxX; x += 2.0) {
                        level.sendParticles(ORANGE_BARRIER_DUST, x, yBase, gz, 1, 0, 0, 0, 0);
                    }
                }
            }
            if (data.clearAbove) {
                drawBoxOutline(level, minX, yTop, minZ, maxX, yTop, maxZ, 2.0);
                drawVerticalLine(level, minX, minZ, yBot, yTop, 1.0);
                drawVerticalLine(level, maxX, minZ, yBot, yTop, 1.0);
                drawVerticalLine(level, minX, maxZ, yBot, yTop, 1.0);
                drawVerticalLine(level, maxX, maxZ, yBot, yTop, 1.0);
            }
            if (data.fillBelow) {
                drawBoxOutline(level, minX, yBot, minZ, maxX, yBot, maxZ, 2.0);
            }
        }

        Iterator<Map.Entry<Integer, Long>> hIt = HISTORY_PREVIEWS.entrySet().iterator();
        while (hIt.hasNext()) {
            Map.Entry<Integer, Long> he = hIt.next();
            if (he.getValue() <= tickCount) {
                hIt.remove();
                continue;
            }
            PlatformHistory.HistoryEntry entry = HISTORY.getById(he.getKey());
            if (entry == null) {
                hIt.remove();
                continue;
            }
            Identifier dimId = Identifier.tryParse(entry.dimension);
            ServerLevel level = null;
            for (ServerLevel sl : server.getAllLevels()) {
                if (sl.dimension().identifier().equals(dimId)) {
                    level = sl;
                    break;
                }
            }
            if (level == null) continue;
            double minX = entry.minX, maxX = entry.maxX + 1.0;
            double minZ = entry.minZ, maxZ = entry.maxZ + 1.0;
            double yTop = entry.maxY + 1.0, yBot = entry.minY;
            drawBoxOutline(level, minX, entry.coreY + 0.5, minZ, maxX, entry.coreY + 0.5, maxZ, 2.0);
            drawBoxOutline(level, minX, yTop, minZ, maxX, yTop, maxZ, 2.5);
            drawBoxOutline(level, minX, yBot, minZ, maxX, yBot, maxZ, 2.5);
            drawVerticalLine(level, minX, minZ, yBot, yTop, 1.5);
            drawVerticalLine(level, maxX, minZ, yBot, yTop, 1.5);
            drawVerticalLine(level, minX, maxZ, yBot, yTop, 1.5);
            drawVerticalLine(level, maxX, maxZ, yBot, yTop, 1.5);
        }
    }

    private static void reply(CommandSourceStack src, Component msg) {
        if (src.getEntity() instanceof ServerPlayer sp) {
            sp.sendSystemMessage(msg);
        } else {
            src.sendSuccess(() -> msg, false);
        }
    }

    private static int sendHistoryPage(CommandSourceStack src, String playerFilter, int page) {
        List<PlatformHistory.HistoryEntry> list = HISTORY.listRecent(playerFilter);
        if (list.isEmpty()) {
            reply(src, Component.literal("§6【平台】§7目前沒有符合條件的平台生成紀錄（需在更新後透過平台生成器生成才會建立快照）。"));
            return 1;
        }
        int pageSize = 6;
        int totalPages = Math.max(1, (list.size() + pageSize - 1) / pageSize);
        int safePage = Math.min(page, totalPages);
        int start = (safePage - 1) * pageSize;
        int end = Math.min(start + pageSize, list.size());

        String header = playerFilter == null
                ? "§6§l✦ 平台生成紀錄（第 " + safePage + "/" + totalPages + " 頁，共 " + list.size() + " 筆）✦"
                : "§6§l✦ " + playerFilter + " 的生成紀錄（第 " + safePage + "/" + totalPages + " 頁）✦";
        reply(src, Component.literal(header));
        for (int i = start; i < end; i++) {
            reply(src, formatHistoryLine(list.get(i)));
        }
        return 1;
    }

    private static Component formatHistoryLine(PlatformHistory.HistoryEntry e) {
        String timeStr = new SimpleDateFormat("MM-dd HH:mm").format(new Date(e.timestamp));
        String sizeStr = e.size3x3 ? "3x3" : "1x1";
        String statusStr = e.restored ? "§8[已復原]" : (e.backupAvailable ? "§a[可復原]" : "§7[已過期]");

        MutableComponent line = Component.literal("§e#" + e.id + " §f" + e.playerName + " §7" + timeStr
                + " §b" + sizeStr + " §7@ (" + e.coreX + "," + e.coreY + "," + e.coreZ + ") " + statusStr + " ");

        line.append(Component.literal("§b[傳送]").withStyle(Style.EMPTY
                .withClickEvent(new ClickEvent.RunCommand("/tp @s " + e.coreX + " " + (e.coreY + 1) + " " + e.coreZ))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("傳送至 (" + e.coreX + ", " + (e.coreY + 1) + ", " + e.coreZ + ")")))));
        line.append(Component.literal(" "));
        line.append(Component.literal("§6[範圍]").withStyle(Style.EMPTY
                .withClickEvent(new ClickEvent.RunCommand("/platform preview " + e.id))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("以橘色結界框顯示影響範圍 20 秒")))));
        if (!e.restored && e.backupAvailable) {
            line.append(Component.literal(" "));
            line.append(Component.literal("§c[復原]").withStyle(Style.EMPTY
                    .withClickEvent(new ClickEvent.RunCommand("/platform restore " + e.id))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("還原紀錄 #" + e.id + " 生成前的所有方塊")))));
        }
        return line;
    }

    private void drawBoxOutline(ServerLevel level, double minX, double y1, double minZ, double maxX, double y2, double maxZ, double step) {
        for (double x = minX; x <= maxX; x += step) {
            level.sendParticles(ORANGE_BARRIER_DUST, x, y1, minZ, 1, 0, 0, 0, 0);
            level.sendParticles(ORANGE_BARRIER_DUST, x, y1, maxZ, 1, 0, 0, 0, 0);
        }
        for (double z = minZ; z <= maxZ; z += step) {
            level.sendParticles(ORANGE_BARRIER_DUST, minX, y1, z, 1, 0, 0, 0, 0);
            level.sendParticles(ORANGE_BARRIER_DUST, maxX, y1, z, 1, 0, 0, 0, 0);
        }
    }

    private void drawVerticalLine(ServerLevel level, double x, double z, double minY, double maxY, double step) {
        for (double y = minY; y <= maxY; y += step) {
            level.sendParticles(ORANGE_BARRIER_DUST, x, y, z, 1, 0, 0, 0, 0);
        }
    }

    public static long getTickCount() {
        return tickCount;
    }

    public static int[] computeBounds(BlockPos center, boolean size3x3) {
        int chunkX = Math.floorDiv(center.getX(), 16);
        int chunkZ = Math.floorDiv(center.getZ(), 16);
        int radius = size3x3 ? 1 : 0;
        int minX = (chunkX - radius) * 16;
        int maxX = (chunkX + radius) * 16 + 15;
        int minZ = (chunkZ - radius) * 16;
        int maxZ = (chunkZ + radius) * 16 + 15;
        return new int[]{minX, maxX, minZ, maxZ};
    }

    public static PlatformCostProvider getCostProvider() {
        return COST_PROVIDER;
    }

    public static void setCostProvider(PlatformCostProvider provider) {
        if (provider != null) {
            COST_PROVIDER = provider;
            customCostProvider = true;
        }
    }

    public static boolean isBypassOp(ServerPlayer player) {
        return SETTINGS != null && SETTINGS.bypassOp
                && player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
    }

    public static long getRemainingCooldownSeconds(ServerPlayer player) {
        if (isBypassOp(player) || SETTINGS == null || SETTINGS.cooldownSeconds <= 0) return 0;
        Long last = LAST_GENERATE_MS.get(player.getUUID());
        if (last == null) return 0;
        long elapsedMs = System.currentTimeMillis() - last;
        long remainMs = SETTINGS.cooldownSeconds * 1000L - elapsedMs;
        return remainMs > 0 ? (remainMs + 999L) / 1000L : 0;
    }

    public static void generatePlatform(ServerLevel level, BlockPos corePos, PlatformData data, ServerPlayer player) {
        if (!isBypassOp(player)) {
            long cdSec = getRemainingCooldownSeconds(player);
            if (cdSec > 0) {
                player.sendSystemMessage(Component.literal("§c【平台】生成冷卻中，請等待 " + cdSec + " 秒後再試！"));
                player.level().playSound(null, player.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.8f, 1.0f);
                return;
            }
            StringBuilder costErr = new StringBuilder();
            if (!COST_PROVIDER.charge(player, data.size3x3, costErr)) {
                player.sendSystemMessage(Component.literal("§c【平台】" + costErr));
                player.level().playSound(null, player.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.8f, 1.0f);
                return;
            }
            LAST_GENERATE_MS.put(player.getUUID(), System.currentTimeMillis());
        }

        int[] bounds = computeBounds(corePos, data.size3x3);
        int minX = bounds[0], maxX = bounds[1], minZ = bounds[2], maxZ = bounds[3];
        int py = corePos.getY();

        Block mainBlock = PlatformConfig.resolveBlock(data.mainBlock, Blocks.STONE);
        Block borderBlock = PlatformConfig.resolveBlock(data.borderBlock, Blocks.DEEPSLATE_BRICKS);
        BlockState mainState = mainBlock.defaultBlockState();
        BlockState borderState = borderBlock.defaultBlockState();
        BlockState airState = Blocks.AIR.defaultBlockState();
        BlockState stoneState = Blocks.STONE.defaultBlockState();
        PlatformData.Pattern pattern = data.getPattern();

        int minY = data.fillBelow ? py - 5 : py;
        int maxY = data.clearAbove ? py + 10 : py;
        PlatformHistory.HistoryEntry entry = HISTORY.createSnapshot(level, corePos, data, player, minX, maxX, minY, maxY, minZ, maxZ);

        PLATFORMS.removeAt(level, corePos);
        removeCoreVisual(level, corePos);
        data.previewUntilTick = 0;

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            int lx = Math.floorMod(x, 16);
            for (int z = minZ; z <= maxZ; z++) {
                int lz = Math.floorMod(z, 16);
                boolean useBorder = switch (pattern) {
                    case PLAIN -> false;
                    case BORDER -> lx == 0 || lx == 15 || lz == 0 || lz == 15;
                    case THICK_BORDER -> lx <= 1 || lx >= 14 || lz <= 1 || lz >= 14;
                    case CHECKER -> ((lx / 2) + (lz / 2)) % 2 != 0;
                };
                cursor.set(x, py, z);
                level.setBlock(cursor, useBorder ? borderState : mainState, 2);

                if (data.clearAbove) {
                    for (int y = py + 1; y <= py + 10; y++) {
                        cursor.set(x, y, z);
                        if (!level.getBlockState(cursor).isAir()) {
                            level.setBlock(cursor, airState, 2);
                        }
                    }
                }
                if (data.fillBelow) {
                    for (int y = py - 5; y <= py - 1; y++) {
                        cursor.set(x, y, z);
                        if (!level.getBlockState(cursor).is(Blocks.STONE)) {
                            level.setBlock(cursor, stoneState, 2);
                        }
                    }
                }
            }
        }

        level.playSound(null, corePos, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.8f, 1.1f);
        String sizeLabel = data.size3x3 ? "3x3 區塊 (48x48)" : "1x1 區塊 (16x16)";
        player.sendSystemMessage(Component.literal("§6【平台】§a已成功生成 " + pattern.displayName + "（" + sizeLabel + "，紀錄 #" + entry.id + "）！"));
    }

    public static void spawnCoreVisual(ServerLevel level, BlockPos pos) {
        String pTag = "platform.core_pos:" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
        AABB box = new AABB(pos).inflate(0.2);
        var existing = level.getEntitiesOfClass(Display.ItemDisplay.class, box,
                e -> e.entityTags().contains("platform.core_visual") && e.entityTags().contains(pTag));
        if (!existing.isEmpty()) return;

        Display.ItemDisplay disp = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, level);
        disp.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        disp.setItemTransform(ItemDisplayContext.NONE);
        disp.setTransformation(new Transformation(new Vector3f(0, 0, 0), new Quaternionf(), new Vector3f(1.03f, 1.03f, 1.03f), new Quaternionf()));
        disp.setBrightnessOverride(new Brightness(14, 14));
        disp.setNoGravity(true);
        disp.addTag("platform.core_visual");
        disp.addTag(pTag);
        ItemStack modelStack = new ItemStack(Items.PAPER);
        modelStack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(MOD_ID, "platform_core"));
        disp.setItemStack(modelStack);
        level.addFreshEntity(disp);
    }

    public static void removeCoreVisual(ServerLevel level, BlockPos pos) {
        String pTag = "platform.core_pos:" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
        AABB box = new AABB(pos).inflate(0.3);
        for (Display.ItemDisplay d : level.getEntitiesOfClass(Display.ItemDisplay.class, box,
                e -> e.entityTags().contains("platform.core_visual") && e.entityTags().contains(pTag))) {
            d.discard();
        }
    }

    public static ItemStack createPlatformCoreItem() {
        ItemStack stack = new ItemStack(Items.LODESTONE);
        stack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(MOD_ID, "platform_core"));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("§6§l✦ 平台生成器"));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("§7放置後右鍵開啟設定介面"),
                Component.literal("§e可依區塊生成 1x1 或 3x3 平台")
        )));
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("sg_platform_core", true);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    public static String blockName(Block block) {
        return block.getName().getString();
    }

    public static String blockId(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }
}
