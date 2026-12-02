package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;

/**
 * То, что отличается между версиями Minecraft.
 * Это вариант для 26.2; для 1.21.11 есть своя копия в versions/1.21.11/src/override.
 */
public final class Compat {
	private Compat() {}

	/** Сообщение в чат, видно только игроку. */
	public static void chat(LocalPlayer player, Component message) {
		player.sendSystemMessage(message);
	}

	/** Предмет из аргумента команды. */
	public static Item item(ItemInput input) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		return input.createItemStack(1).getItem();
	}
}
