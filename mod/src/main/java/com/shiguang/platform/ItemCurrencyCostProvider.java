package com.shiguang.platform;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public class ItemCurrencyCostProvider implements PlatformCostProvider {
    private final PlatformSettings settings;

    public ItemCurrencyCostProvider(PlatformSettings settings) {
        this.settings = settings;
    }

    private Item resolveItem(String idStr, Item fallback) {
        if (idStr == null || idStr.isBlank()) return Items.AIR;
        try {
            Identifier id = Identifier.parse(idStr);
            if (BuiltInRegistries.ITEM.containsKey(id)) {
                return BuiltInRegistries.ITEM.getValue(id);
            }
        } catch (Exception ignored) {}
        return fallback;
    }

    private int requiredAmount(boolean size3x3) {
        return Math.max(0, size3x3 ? settings.cost3x3 : settings.cost1x1);
    }

    private int ratio() {
        return Math.max(1, settings.compressedRatio);
    }

    private int countItem(Inventory inv, Item target) {
        if (target == Items.AIR) return 0;
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(target)) {
                total += s.getCount();
            }
        }
        return total;
    }

    private void removeItem(Inventory inv, Item target, int amount) {
        if (amount <= 0 || target == Items.AIR) return;
        int remaining = amount;
        for (int i = 0; i < inv.getContainerSize() && remaining > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(target)) {
                int take = Math.min(remaining, s.getCount());
                s.shrink(take);
                remaining -= take;
                if (s.isEmpty()) {
                    inv.setItem(i, ItemStack.EMPTY);
                }
            }
        }
    }

    @Override
    public Component describeCost(boolean size3x3) {
        int cost = requiredAmount(size3x3);
        Item base = resolveItem(settings.baseItem, Items.DIAMOND);
        Item comp = resolveItem(settings.compressedItem, Items.DIAMOND_BLOCK);
        String baseName = base.getName(new ItemStack(base)).getString();
        if (comp != Items.AIR && ratio() > 1 && cost >= ratio() && cost % ratio() == 0) {
            String compName = comp.getName(new ItemStack(comp)).getString();
            return Component.literal("§b" + cost + " × " + baseName + " §7(或等量 " + (cost / ratio()) + " × " + compName + ")");
        }
        if (comp != Items.AIR && ratio() > 1) {
            String compName = comp.getName(new ItemStack(comp)).getString();
            return Component.literal("§b" + cost + " × " + baseName + " §7(支援 " + compName + " 1:" + ratio() + " 換算)");
        }
        return Component.literal("§b" + cost + " × " + baseName);
    }

    @Override
    public Component describePlayerBalance(ServerPlayer player) {
        Inventory inv = player.getInventory();
        Item base = resolveItem(settings.baseItem, Items.DIAMOND);
        Item comp = resolveItem(settings.compressedItem, Items.DIAMOND_BLOCK);
        int baseCount = countItem(inv, base);
        int compCount = countItem(inv, comp);
        int total = baseCount + compCount * ratio();
        String baseName = base.getName(new ItemStack(base)).getString();
        if (comp != Items.AIR && compCount > 0) {
            String compName = comp.getName(new ItemStack(comp)).getString();
            return Component.literal("§f" + total + " §7(" + baseCount + " " + baseName + " + " + compCount + " " + compName + ")");
        }
        return Component.literal("§f" + total + " × " + baseName);
    }

    @Override
    public boolean hasEnough(ServerPlayer player, boolean size3x3) {
        int cost = requiredAmount(size3x3);
        if (cost <= 0) return true;
        Inventory inv = player.getInventory();
        Item base = resolveItem(settings.baseItem, Items.DIAMOND);
        Item comp = resolveItem(settings.compressedItem, Items.DIAMOND_BLOCK);
        int total = countItem(inv, base) + countItem(inv, comp) * ratio();
        return total >= cost;
    }

    @Override
    public boolean charge(ServerPlayer player, boolean size3x3, StringBuilder errorOut) {
        int cost = requiredAmount(size3x3);
        if (cost <= 0) return true;

        Inventory inv = player.getInventory();
        Item base = resolveItem(settings.baseItem, Items.DIAMOND);
        Item comp = resolveItem(settings.compressedItem, Items.DIAMOND_BLOCK);
        int r = ratio();

        int totalBase = countItem(inv, base);
        int totalComp = countItem(inv, comp);
        int totalValue = totalBase + totalComp * r;

        if (totalValue < cost) {
            String baseName = base.getName(new ItemStack(base)).getString();
            errorOut.append("材料不足！需要等價 ").append(cost).append(" 個").append(baseName)
                    .append("（目前擁有 ").append(totalValue).append(" 個）。");
            return false;
        }

        int rem = cost;
        int takeComp = (comp != Items.AIR && r > 1) ? Math.min(totalComp, rem / r) : 0;
        rem -= takeComp * r;
        int takeBase = Math.min(totalBase, rem);
        rem -= takeBase;

        int refundBase = 0;
        if (rem > 0 && comp != Items.AIR && totalComp > takeComp) {
            takeComp += 1;
            refundBase = r - rem;
        }

        removeItem(inv, comp, takeComp);
        removeItem(inv, base, takeBase);

        while (refundBase > 0) {
            int give = Math.min(refundBase, base.getDefaultMaxStackSize());
            inv.placeItemBackInInventory(new ItemStack(base, give), Prediction.SERVER_ONLY);
            refundBase -= give;
        }
        return true;
    }
}
