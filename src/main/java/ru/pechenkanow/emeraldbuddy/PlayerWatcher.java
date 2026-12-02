package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Питомец замечает других игроков: здоровается, комментирует их снаряжение, видит, кто крадётся. */
public final class PlayerWatcher {
	private static final Map<String, Long> GREETED = new HashMap<>();
	private static final Map<String, Long> COMMENTED = new HashMap<>();
	private static Set<String> nearBefore = Set.of();
	private static int tickCounter;

	private PlayerWatcher() {}

	public static void tick(Minecraft mc) {
		if (!PetConfig.get().watchPlayers || mc.player == null || mc.level == null) return;
		if (++tickCounter % 20 != 0) return;
		LocalPlayer me = mc.player;
		EmeraldPet pet = EmeraldBuddyClient.pet();
		long now = System.currentTimeMillis();
		java.util.HashSet<String> near = new java.util.HashSet<>();
		for (AbstractClientPlayer other : mc.level.players()) {
			if (other == me || other.isInvisible()) continue;
			double d = other.distanceTo(me);
			if (d > 12) continue;
			String name = other.getName().getString();
			near.add(name);
			// Появился рядом — поздороваться (раз в 10 минут).
			if (!nearBefore.contains(name) && now - GREETED.getOrDefault(name, 0L) > 600_000) {
				GREETED.put(name, now);
				if (pet != null) pet.lookAt(other.getEyePosition(), 60);
				Brain.setExtra(name);
				PetEvents.trigger(Friends.known().containsKey(name) ? "player_friend" : "player_near", 200);
				Brain.setExtra("");
				continue;
			}
			// Крадётся совсем рядом.
			if (other.isShiftKeyDown() && d < 4 && now - COMMENTED.getOrDefault(name + "#sneak", 0L) > 300_000) {
				COMMENTED.put(name + "#sneak", now);
				if (pet != null) pet.lookAt(other.getEyePosition(), 60);
				Emotion.set(Emotion.Kind.SURPRISED, 40);
				Brain.setExtra(name);
				PetEvents.trigger("player_sneak", 200);
				Brain.setExtra("");
				continue;
			}
			// Крутое снаряжение (раз в 20 минут на игрока).
			if (now - COMMENTED.getOrDefault(name + "#gear", 0L) > 1_200_000) {
				String gear = gear(other);
				if (gear != null) {
					COMMENTED.put(name + "#gear", now);
					Brain.setExtra(name + "|" + gear);
					PetEvents.trigger("player_gear", 600);
					Brain.setExtra("");
				}
			}
		}
		nearBefore = near;
	}

	private static String gear(Player p) {
		ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
		String c = chest.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(chest.getItem()).getPath();
		if (c.startsWith("netherite")) return "незеритовая броня";
		if (c.equals("elytra")) return "элитры";
		if (c.startsWith("diamond")) return "алмазная броня";
		String hand = p.getMainHandItem().isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath();
		if (hand.equals("mace")) return "булава";
		if (hand.startsWith("netherite_sword")) return "незеритовый меч";
		if (hand.equals("trident")) return "трезубец";
		return null;
	}

	/** Ответ на «кто рядом?». */
	public static String whoIsNear() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) return null;
		List<String> list = new ArrayList<>();
		for (AbstractClientPlayer other : mc.level.players()) {
			if (other == mc.player || other.isInvisible()) continue;
			int d = (int) other.distanceTo(mc.player);
			if (d <= 64) list.add(other.getName().getString() + " (" + d + " бл., " + PetEvents.direction(mc.player, other.position()) + ")");
		}
		return list.isEmpty() ? "Рядом никого нет. Только мы вдвоём!" : "Рядом: " + String.join(", ", list) + ".";
	}
}
