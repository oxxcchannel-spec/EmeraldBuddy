package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** «Запомни, тут база» → «Где база?» — направление и расстояние. */
public final class Places {
	private Places() {}

	/** Ключ текущего мира: сервер (или одиночная игра) + измерение. */
	private static String worldKey() {
		Minecraft mc = Minecraft.getInstance();
		String server = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "singleplayer";
		String dim = "overworld";
		if (mc.level != null) {
			if (mc.level.dimension() == Level.NETHER) dim = "nether";
			else if (mc.level.dimension() == Level.END) dim = "end";
		}
		return server + "|" + dim + "|";
	}

	public static String normalize(String name) {
		return name.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N} ]", "").strip();
	}

	public static String remember(String name) {
		LocalPlayer p = Minecraft.getInstance().player;
		if (p == null || name.isBlank()) return null;
		String n = normalize(name);
		PetConfig.get().places.put(worldKey() + n, p.getBlockX() + " " + p.getBlockY() + " " + p.getBlockZ());
		PetConfig.save();
		return n;
	}

	public static boolean forget(String name) {
		boolean removed = PetConfig.get().places.remove(worldKey() + normalize(name)) != null;
		PetConfig.save();
		return removed;
	}

	public static List<String> names() {
		String k = worldKey();
		List<String> out = new ArrayList<>();
		for (String key : PetConfig.get().places.keySet()) if (key.startsWith(k)) out.add(key.substring(k.length()));
		return out;
	}

	/** Ищет место по имени (можно частично: «база» найдёт «моя база»). */
	public static String where(String name) {
		LocalPlayer p = Minecraft.getInstance().player;
		if (p == null) return null;
		String n = normalize(name);
		String k = worldKey();
		for (Map.Entry<String, String> e : PetConfig.get().places.entrySet()) {
			if (!e.getKey().startsWith(k)) continue;
			String place = e.getKey().substring(k.length());
			if (!place.equals(n) && !place.contains(n) && !n.contains(place)) continue;
			String[] xyz = e.getValue().split(" ");
			Vec3 target = new Vec3(Integer.parseInt(xyz[0]) + 0.5, Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]) + 0.5);
			int dist = (int) Math.round(Math.sqrt(Math.pow(target.x - p.getX(), 2) + Math.pow(target.z - p.getZ(), 2)));
			if (dist < 4) return "«" + place + "» — ты прямо тут!";
			return "«" + place + "»: " + dist + " блоков, " + PetEvents.direction(p, target)
					+ " (X " + xyz[0] + ", Y " + xyz[1] + ", Z " + xyz[2] + ")";
		}
		return null;
	}
}
