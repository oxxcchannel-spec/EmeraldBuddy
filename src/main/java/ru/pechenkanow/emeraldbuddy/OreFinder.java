package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * «Найди железо» — ищет ОТКРЫТУЮ руду (рядом есть воздух или вода) в радиусе 10 блоков
 * и подсвечивает её частицами. Скрытую в камне руду не показывает — это было бы читерство.
 */
public final class OreFinder {
	/** русское слово → часть id блока. */
	private static final Map<String, String> ORES = new LinkedHashMap<>();

	static {
		ORES.put("алмаз", "diamond_ore");
		ORES.put("изумруд", "emerald_ore");
		ORES.put("желез", "iron_ore");
		ORES.put("угол", "coal_ore");
		ORES.put("угл", "coal_ore");
		ORES.put("золот", "gold_ore");
		ORES.put("мед", "copper_ore");
		ORES.put("редстоун", "redstone_ore");
		ORES.put("красн", "redstone_ore");
		ORES.put("лазурит", "lapis_ore");
		ORES.put("кварц", "quartz_ore");
		ORES.put("обломк", "ancient_debris");
		ORES.put("незерит", "ancient_debris");
	}

	private static final List<BlockPos> HIGHLIGHT = new ArrayList<>();
	private static int highlightTicks;

	private OreFinder() {}

	/** Если вопрос — просьба найти руду, ищет и возвращает ответ, иначе null. */
	public static String tryParse(String question) {
		String q = question.toLowerCase(Locale.ROOT).replace('ё', 'е');
		if (!(q.contains("найди") || q.contains("поищи") || q.contains("где есть") || q.contains("ищи"))) return null;
		for (Map.Entry<String, String> e : ORES.entrySet()) {
			if (q.contains(e.getKey())) return find(e.getValue(), e.getKey());
		}
		return null;
	}

	public static String find(String idPart, String ruName) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		ClientLevel lvl = mc.level;
		if (p == null || lvl == null) return null;
		HIGHLIGHT.clear();
		BlockPos c = p.blockPosition();
		BlockPos nearest = null;
		double best = Double.MAX_VALUE;
		int r = 10;
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
		for (int dx = -r; dx <= r; dx++) {
			for (int dy = -r; dy <= r; dy++) {
				for (int dz = -r; dz <= r; dz++) {
					m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
					BlockState s = lvl.getBlockState(m);
					if (s.isAir()) continue;
					if (!BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath().contains(idPart)) continue;
					BlockPos pos = m.immutable();
					if (!exposed(lvl, pos)) continue;
					HIGHLIGHT.add(pos);
					double d = pos.distSqr(c);
					if (d < best) {
						best = d;
						nearest = pos;
					}
				}
			}
		}
		if (nearest == null) {
			return "Не вижу рядом открытой руды (" + ruName + "...). Давай покопаем в другом месте!";
		}
		highlightTicks = 200;
		int dist = (int) Math.round(Math.sqrt(best));
		return "Нашёл! " + HIGHLIGHT.size() + " шт., ближайшая — " + dist + " бл., " + PetEvents.direction(p, Vec3.atCenterOf(nearest)) + ". Подсвечиваю!";
	}

	public static void tick(Minecraft mc) {
		if (highlightTicks <= 0 || mc.level == null) return;
		highlightTicks--;
		if (highlightTicks % 5 != 0) return;
		for (BlockPos pos : HIGHLIGHT) {
			for (int i = 0; i < 2; i++) {
				mc.level.addParticle(ParticleTypes.END_ROD,
						pos.getX() + Math.random(), pos.getY() + Math.random(), pos.getZ() + Math.random(), 0, 0.01, 0);
			}
		}
	}

	private static boolean exposed(ClientLevel lvl, BlockPos pos) {
		for (Direction d : Direction.values()) {
			BlockState s = lvl.getBlockState(pos.relative(d));
			if (s.isAir() || !s.getFluidState().isEmpty()) return true;
		}
		return false;
	}
}
