package com.shiguang.platform;

import eu.pb4.sgui.api.ClickType;
import eu.pb4.sgui.api.elements.GuiElementBuilder;
import eu.pb4.sgui.api.gui.SimpleGui;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class PlatformGui {
    private static final Map<UUID, Long> LAST_CLICK_MS = new ConcurrentHashMap<>();

    private PlatformGui() {}

    private static boolean allowButtonClick(ServerPlayer player, ClickType type) {
        if (type == null || type.shift || (!type.isLeft && !type.isRight)) {
            return false;
        }
        long now = System.currentTimeMillis();
        Long prev = LAST_CLICK_MS.get(player.getUUID());
        if (prev != null && (now - prev) < 180L) {
            return false;
        }
        LAST_CLICK_MS.put(player.getUUID(), now);
        return true;
    }

    private static Item item(String path) {
        return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(path));
    }

    public static void openMain(ServerPlayer player, ServerLevel level, BlockPos pos, PlatformData data) {
        SimpleGui gui = new SimpleGui(MenuType.GENERIC_9x6, player, false);
        renderMain(gui, player, level, pos, data);
        gui.open();
    }

    private static void renderMain(SimpleGui gui, ServerPlayer player, ServerLevel level, BlockPos pos, PlatformData data) {
        String bgGlyph = switch (data.getPattern()) {
            case BORDER -> "\uE001";
            case PLAIN -> "\uE002";
            case CHECKER -> "\uE003";
            case THICK_BORDER -> "\uE004";
        };
        Component title = Component.empty()
                .append(Component.literal("\uF808" + bgGlyph + "\uF820").withStyle(Style.EMPTY
                        .withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath(PlatformMod.MOD_ID, "ui")))
                        .withColor(0xFFFFFF)))
                .append(Component.literal("§6§l✦ §f§l平台生成器 §6§l✦"));
        gui.setTitle(title);

        for (int i = 0; i < 54; i++) {
            gui.clearSlot(i);
        }

        // Red zone (slots 10..13): 4 platform patterns (一般、棋盤、邊框、加粗邊框)
        PlatformData.Pattern[] patterns = PlatformData.Pattern.values();
        for (int i = 0; i < patterns.length; i++) {
            PlatformData.Pattern p = patterns[i];
            boolean selected = data.getPattern() == p;
            ItemStack iconStack = new ItemStack(Items.PAPER);
            iconStack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(PlatformMod.MOD_ID, "icon_" + p.id));
            GuiElementBuilder b = GuiElementBuilder.from(iconStack)
                    .setName(Component.literal((selected ? "§a✔ " : "§c") + "§l" + p.displayName))
                    .addLoreLine(Component.literal("§7" + p.description))
                    .addLoreLine(Component.literal(selected ? "§a目前選用此樣式" : "§e點擊切換為此樣式"))
                    .setCallback(type -> {
                        if (!allowButtonClick(player, type)) return;
                        data.setPattern(p);
                        PlatformMod.PLATFORMS.save();
                        playClick(player);
                        renderMain(gui, player, level, pos, data);
                    });
            if (selected) {
                b.glow();
            }
            gui.setSlot(10 + i, b);
        }

        // Purple zone (slots 19..21): Size (1 / 3), Clear Above, Fill Below
        ItemStack sizeStack = new ItemStack(Items.PAPER);
        sizeStack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(PlatformMod.MOD_ID, data.size3x3 ? "icon_size_3" : "icon_size_1"));
        gui.setSlot(19, GuiElementBuilder.from(sizeStack)
                .setName(Component.literal("§d§l平台大小：" + (data.size3x3 ? "§e3x3 區塊 (48x48)" : "§b1x1 區塊 (16x16)")))
                .addLoreLine(Component.literal("§7以平台生成器所在區塊為中心"))
                .addLoreLine(Component.literal("§e點擊切換 1x1 / 3x3 區塊"))
                .setCallback(type -> {
                    if (!allowButtonClick(player, type)) return;
                    data.size3x3 = !data.size3x3;
                    PlatformMod.PLATFORMS.save();
                    playClick(player);
                    renderMain(gui, player, level, pos, data);
                }));

        gui.setSlot(20, new GuiElementBuilder(new ItemStack(data.clearAbove ? item("lime_dye") : item("gray_dye")))
                .setName(Component.literal("§d§l清空上方區域：" + (data.clearAbove ? "§a開啟" : "§c關閉")))
                .addLoreLine(Component.literal("§7生成時清空平台上方 10 格方塊"))
                .addLoreLine(Component.literal("§e點擊切換 開啟 / 關閉"))
                .setCallback(type -> {
                    if (!allowButtonClick(player, type)) return;
                    data.clearAbove = !data.clearAbove;
                    PlatformMod.PLATFORMS.save();
                    playClick(player);
                    renderMain(gui, player, level, pos, data);
                }));

        gui.setSlot(21, new GuiElementBuilder(new ItemStack(data.fillBelow ? Items.STONE : Items.BARRIER))
                .setName(Component.literal("§d§l填補下方區域：" + (data.fillBelow ? "§a開啟" : "§c關閉")))
                .addLoreLine(Component.literal("§7生成時在平台下方填補 5 格石頭"))
                .addLoreLine(Component.literal("§e點擊切換 開啟 / 關閉"))
                .setCallback(type -> {
                    if (!allowButtonClick(player, type)) return;
                    data.fillBelow = !data.fillBelow;
                    PlatformMod.PLATFORMS.save();
                    playClick(player);
                    renderMain(gui, player, level, pos, data);
                }));

        // Blue zone (slots 15, 16, 24, 25): transparent hover items over seamless GUI preview
        int[] previewSlots = {15, 16, 24, 25};
        for (int slot : previewSlots) {
            ItemStack preview = new ItemStack(Items.PAPER);
            preview.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(PlatformMod.MOD_ID, "empty_slot"));
            preview.set(DataComponents.CUSTOM_NAME, Component.literal("§9§l平面模型預覽（" + data.getPattern().displayName + "）"));
            gui.setSlot(slot, GuiElementBuilder.from(preview)
                    .addLoreLine(Component.literal("§7固定以黑／白混凝土示意平面樣式")));
        }

        // Yellow zone (slots 37, 38): Custom main & border blocks
        Block mainBlock = PlatformConfig.resolveBlock(data.mainBlock, Blocks.STONE);
        Block borderBlock = PlatformConfig.resolveBlock(data.borderBlock, Blocks.DEEPSLATE_BRICKS);

        gui.setSlot(37, new GuiElementBuilder(mainBlock.asItem())
                .setName(Component.literal("§e§l主平面方塊：§f" + PlatformMod.blockName(mainBlock)))
                .addLoreLine(Component.literal("§7一般平台全區／邊框內部／棋盤格 A"))
                .addLoreLine(Component.literal("§a拿著允許的原版方塊點擊此格即可設定"))
                .addLoreLine(Component.literal("§7空手右鍵：重設為石頭"))
                .setCallback(type -> {
                    if (!allowButtonClick(player, type)) return;
                    handleBlockSlot(gui, player, level, pos, data, true, type.isRight);
                }));

        gui.setSlot(38, new GuiElementBuilder(borderBlock.asItem())
                .setName(Component.literal("§e§l邊框／次方塊：§f" + PlatformMod.blockName(borderBlock)))
                .addLoreLine(Component.literal("§7邊框／加粗邊框外圍／棋盤格 B"))
                .addLoreLine(Component.literal("§a拿著允許的原版方塊點擊此格即可設定"))
                .addLoreLine(Component.literal("§7空手右鍵：重設為深板岩磚"))
                .setCallback(type -> {
                    if (!allowButtonClick(player, type)) return;
                    handleBlockSlot(gui, player, level, pos, data, false, type.isRight);
                }));

        // Orange zone (slot 41): Range preview toggle
        boolean previewActive = data.previewUntilTick > PlatformMod.getTickCount();
        gui.setSlot(41, new GuiElementBuilder(new ItemStack(previewActive ? Items.GLOWSTONE : item("orange_stained_glass")))
                .setName(Component.literal("§6§l顯示生成範圍：" + (previewActive ? "§a顯示中" : "§7已關閉")))
                .addLoreLine(Component.literal("§7以橘色結界邊框標示生成區塊與高度"))
                .addLoreLine(Component.literal("§e點擊切換顯示（每次持續 30 秒）"))
                .setCallback(type -> {
                    if (!allowButtonClick(player, type)) return;
                    if (data.previewUntilTick > PlatformMod.getTickCount()) {
                        data.previewUntilTick = 0;
                        player.sendSystemMessage(Component.literal("§6【平台】§7已關閉範圍預覽。"));
                    } else {
                        data.previewUntilTick = PlatformMod.getTickCount() + 20L * 30L;
                        player.sendSystemMessage(Component.literal("§6【平台】§e已開啟範圍結界預覽（持續 30 秒）。"));
                    }
                    playClick(player);
                    renderMain(gui, player, level, pos, data);
                }));

        // Brown zone (slot 43): Generate button -> Confirm GUI
        boolean isOp = PlatformMod.isBypassOp(player);
        long cdSec = PlatformMod.getRemainingCooldownSeconds(player);
        GuiElementBuilder genBtn = new GuiElementBuilder(item("brown_concrete"))
                .setName(Component.literal("§6§l✦ 生成平台"))
                .addLoreLine(Component.literal("§7點擊進入最終確認畫面"))
                .addLoreLine(Component.literal("§c注意：區域內現有方塊將會被清空或覆蓋！"));
        if (isOp) {
            genBtn.addLoreLine(Component.literal("§a管理員權限：免消耗／無冷卻限制"));
        } else {
            genBtn.addLoreLine(Component.literal("§e需要消耗：").append(PlatformMod.getCostProvider().describeCost(data.size3x3)));
            genBtn.addLoreLine(Component.literal("§7目前持有：").append(PlatformMod.getCostProvider().describePlayerBalance(player)));
            if (cdSec > 0) {
                genBtn.addLoreLine(Component.literal("§c冷卻中：剩餘 " + cdSec + " 秒"));
            }
        }
        gui.setSlot(43, genBtn.setCallback(type -> {
                    if (!allowButtonClick(player, type)) return;
                    playClick(player);
                    openConfirm(player, level, pos, data);
                }));
    }

    private static void handleBlockSlot(SimpleGui gui, ServerPlayer player, ServerLevel level, BlockPos pos, PlatformData data, boolean isMain, boolean isRight) {
        ItemStack carried = player.containerMenu.getCarried();
        if (carried.isEmpty()) {
            if (isRight) {
                if (isMain) data.mainBlock = "minecraft:stone";
                else data.borderBlock = "minecraft:deepslate_bricks";
                PlatformMod.PLATFORMS.save();
                playClick(player);
                renderMain(gui, player, level, pos, data);
            } else {
                player.sendSystemMessage(Component.literal("§e【平台】請從下方物品欄拿取石頭、鵝卵石、砂岩、石磚或混凝土後點擊此格。"));
            }
            return;
        }

        if (carried.has(DataComponents.CUSTOM_DATA) || carried.has(DataComponents.ITEM_MODEL)) {
            player.sendSystemMessage(Component.literal("§c【平台】僅限使用純原版方塊，無法使用自製／模組物品！"));
            player.level().playSound(null, player.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.8f, 1.0f);
            return;
        }

        Block block = Block.byItem(carried.getItem());
        if (!PlatformConfig.isAllowed(block)) {
            player.sendSystemMessage(Component.literal("§c【平台】此方塊不在允許清單內！僅限石頭、鵝卵石、砂岩、石磚、深板岩磚與各色混凝土等（可於 config/platform/allowed_blocks.txt 增減）。"));
            player.level().playSound(null, player.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.8f, 1.0f);
            return;
        }

        String id = PlatformMod.blockId(block);
        if (isMain) data.mainBlock = id;
        else data.borderBlock = id;
        PlatformMod.PLATFORMS.save();
        playClick(player);
        renderMain(gui, player, level, pos, data);
    }

    public static void openConfirm(ServerPlayer player, ServerLevel level, BlockPos pos, PlatformData data) {
        SimpleGui confirm = new SimpleGui(MenuType.GENERIC_9x3, player, false);
        confirm.setTitle(Component.literal("§c§l⚠ 確認生成平台？"));

        ItemStack filler = new GuiElementBuilder(item("black_stained_glass_pane"))
                .setName(Component.literal(" "))
                .setComponent(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(true, new ReferenceLinkedOpenHashSet<>()))
                .asStack();
        for (int i = 0; i < 27; i++) {
            confirm.setSlot(i, filler);
        }

        String sizeStr = data.size3x3 ? "3x3 區塊 (48x48)" : "1x1 區塊 (16x16)";
        boolean isOp = PlatformMod.isBypassOp(player);
        long cdSec = PlatformMod.getRemainingCooldownSeconds(player);
        boolean hasEnough = isOp || PlatformMod.getCostProvider().hasEnough(player, data.size3x3);

        GuiElementBuilder warnItem = new GuiElementBuilder(Items.TNT)
                .setName(Component.literal("§c§l警告：區域內方塊將會被清空覆蓋！"))
                .addLoreLine(Component.literal("§7樣式：§f" + data.getPattern().displayName + " §7(" + sizeStr + ")"))
                .addLoreLine(Component.literal("§7上方清空 10 格：" + (data.clearAbove ? "§c會強制清空所有方塊" : "§a關閉")))
                .addLoreLine(Component.literal("§7下方填補 5 格：" + (data.fillBelow ? "§e會填補為石頭" : "§a關閉")));
        if (isOp) {
            warnItem.addLoreLine(Component.literal("§a管理員權限：免消耗／無冷卻限制"));
        } else {
            warnItem.addLoreLine(Component.literal("§e本次消耗：").append(PlatformMod.getCostProvider().describeCost(data.size3x3)));
            warnItem.addLoreLine(Component.literal("§7目前持有：").append(PlatformMod.getCostProvider().describePlayerBalance(player)));
        }
        warnItem.addLoreLine(Component.literal("§c此操作無法復原，請確認範圍內無重要建築！"));
        confirm.setSlot(13, warnItem);

        GuiElementBuilder confirmBtn = new GuiElementBuilder(hasEnough && cdSec == 0 ? item("lime_concrete") : item("gray_concrete"))
                .setName(Component.literal(hasEnough && cdSec == 0 ? "§a§l✔ 確認生成平台" : "§c§l✖ 目前無法生成"));
        if (cdSec > 0) {
            confirmBtn.addLoreLine(Component.literal("§c生成冷卻中，剩餘 " + cdSec + " 秒"));
        } else if (!hasEnough) {
            confirmBtn.addLoreLine(Component.literal("§c材料不足，請補齊後再試"));
        } else {
            confirmBtn.addLoreLine(Component.literal("§7點擊立即於區塊內生成平台"));
        }
        confirm.setSlot(11, confirmBtn.setCallback(type -> {
                    if (!allowButtonClick(player, type)) return;
                    confirm.close();
                    PlatformMod.generatePlatform(level, pos, data, player);
                }));

        confirm.setSlot(15, new GuiElementBuilder(item("red_concrete"))
                .setName(Component.literal("§c§l✖ 取消返回"))
                .addLoreLine(Component.literal("§7返回平台設定介面"))
                .setCallback(type -> {
                    if (!allowButtonClick(player, type)) return;
                    playClick(player);
                    openMain(player, level, pos, data);
                }));

        confirm.open();
    }

    private static void playClick(ServerPlayer player) {
        player.level().playSound(null, player.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.MASTER, 0.6f, 1.0f);
    }
}
