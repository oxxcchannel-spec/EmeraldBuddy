package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;

/** То, что отличается между версиями Minecraft — вариант для 1.21.11. */
public final class Compat {
	private Compat() {}

	public static void chat(LocalPlayer player, Component message) {
		player.displayClientMessage(message, false);
	}

	public static Item item(ItemInput input) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		return input.createItemStack(1, false).getItem();
	}
}
