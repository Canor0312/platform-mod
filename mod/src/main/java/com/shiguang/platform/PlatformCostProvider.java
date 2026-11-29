package com.shiguang.platform;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * Decoupled cost/currency abstraction for platform generation.
 * Defaults to {@link ItemCurrencyCostProvider}, and can be swapped by an external economy bridge.
 */
public interface PlatformCostProvider {
    Component describeCost(boolean size3x3);

    Component describePlayerBalance(ServerPlayer player);

    boolean hasEnough(ServerPlayer player, boolean size3x3);

    boolean charge(ServerPlayer player, boolean size3x3, StringBuilder errorOut);
}
