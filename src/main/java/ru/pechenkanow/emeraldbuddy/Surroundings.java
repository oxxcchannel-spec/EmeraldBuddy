package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Питомец видит, что вокруг: мобов, животных, постройки (особенно сверху, в полёте).
 * Смотрит на интересное, иногда комментирует и рассказывает об этом ИИ.
 */
public final class Surroundings {
	public static final Map<String, String> RU = new HashMap<>();

	static {
		String[][] n = {
				{"cow", "корова"}, {"pig", "свинья"}, {"sheep", "овечка"}, {"chicken", "курица"}, {"horse", "лошадь"},
				{"donkey", "ослик"}, {"rabbit", "кролик"}, {"fox", "лиса"}, {"wolf", "волк"}, {"cat", "котик"},
				{"parrot", "попугай"}, {"bee", "пчела"}, {"axolotl", "аксолотль"}, {"frog", "лягушка"}, {"turtle", "черепаха"},
				{"panda", "панда"}, {"goat", "коза"}, {"camel", "верблюд"}, {"llama", "лама"}, {"sniffer", "нюхач"},
				{"armadillo", "броненосец"}, {"dolphin", "дельфин"}, {"polar_bear", "белый медведь"}, {"allay", "тихоня"},
				{"villager", "житель"}, {"wandering_trader", "торговец"}, {"iron_golem", "железный голем"}, {"mooshroom", "грибная корова"},
				{"ocelot", "оцелот"}, {"squid", "кальмар"}, {"glow_squid", "светящийся кальмар"}, {"strider", "лавомерка"},
				{"zombie", "зомби"}, {"husk", "кадавр"}, {"drowned", "утопленник"}, {"skeleton", "скелет"}, {"stray", "зимогор"},
				{"spider", "паук"}, {"cave_spider", "пещерный паук"}, {"creeper", "крипер"}, {"enderman", "эндермен"},
				{"witch", "ведьма"}, {"slime", "слизень"}, {"phantom", "фантом"}, {"pillager", "разбойник"}, {"blaze", "ифрит"},
				{"ghast", "гаст"}, {"piglin", "пиглин"}, {"hoglin", "хоглин"}, {"warden", "хранитель"}, {"breeze", "вихрь"},
				{"wither_skeleton", "скелет-иссушитель"}, {"magma_cube", "магмовый куб"}, {"bogged", "болотник"}, {"creaking", "скрипун"},
		};
		for (String[] p : n) RU.put(p[0], p[1]);
	}

	private static final Set<String> HOSTILE = Set.of("zombie", "husk", "drowned", "skeleton", "stray", "spider", "cave_spider",
			"enderman", "witch", "slime", "phantom", "pillager", "blaze", "ghast", "hoglin", "warden", "breeze",
			"wither_skeleton", "magma_cube", "bogged", "creaking", "vindicator", "evoker", "ravager");

	private static final Set<String> BUILD_HINTS = Set.of("planks", "bricks", "glass", "wool", "concrete", "stairs", "slab",
			"door", "fence", "terracotta", "bed", "chest", "torch", "lantern", "carpet", "pane", "trapdoor", "wall", "bookshelf",
			"crafting_table", "furnace", "stripped", "polished", "smooth", "chiseled", "cut_", "barrel");

	private static final Map<String, Long> SEEN_TYPES = new HashMap<>();
	private static final Map<Long, Long> SEEN_BUILDS = new HashMap<>();
	private static int tickCounter;
	private static int lookBuildTicks;
	private static String summary = "";

	private Surroundings() {}

	public static boolean lookingAtBuild() {
		return lookBuildTicks > 0;
	}

	public static void tick(Minecraft mc) {
		LocalPlayer p = mc.player;
		ClientLevel lvl = mc.level;
		EmeraldPet pet = EmeraldBuddyClient.pet();
		if (p == null || lvl == null || pet == null) return;
		if (lookBuildTicks > 0) lookBuildTicks--;
		tickCounter++;
		if (pet.flying && tickCounter % 30 == 0) scanBuildsBelow(lvl, p);
		if (tickCounter % 40 == 0) scanEntities(lvl, p, pet);
	}

	// ------------------------------------------------------------------ существа рядом

	private static void scanEntities(ClientLevel lvl, LocalPlayer p, EmeraldPet pet) {
		Vec3 from = pet.soundPos();
		Map<String, Integer> counts = new LinkedHashMap<>();
		Entity interesting = null;
		String interestingType = null;
		double bestD = Double.MAX_VALUE;
		long now = System.currentTimeMillis();
		for (Entity e : lvl.entitiesForRendering()) {
			if (e == p || e instanceof Player) continue;
			double d = e.position().distanceTo(from);
			if (d > 14) continue;
			String type = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
			String ru = RU.get(type);
			if (ru == null) continue;
			counts.merge(ru, 1, Integer::sum);
			// Новый для питомца вид (не видел 5 минут) — интересно!
			if (now - SEEN_TYPES.getOrDefault(type, 0L) > 300_000 && d < bestD && d < 10) {
				bestD = d;
				interesting = e;
				interestingType = type;
			}
		}
		StringBuilder sb = new StringBuilder();
		for (Map.Entry<String, Integer> c : counts.entrySet()) {
			if (sb.length() > 0) sb.append(", ");
			sb.append(c.getKey());
			if (c.getValue() > 1) sb.append(" ×").append(c.getValue());
		}
		summary = sb.toString();

		if (interesting != null) {
			SEEN_TYPES.put(interestingType, now);
			pet.lookAt(interesting.getEyePosition(), 60);
			boolean hostile = HOSTILE.contains(interestingType);
			Brain.setExtra(RU.get(interestingType));
			Brain.setDirection(PetEvents.direction(p, interesting.position()));
			// Враги важнее — про них говорит чаще, про животных изредка.
			PetEvents.trigger(hostile ? "see_hostile" : "see_mob", hostile ? 600 : 2400);
			Brain.setExtra("");
			Brain.setDirection("");
		}
	}

	// ------------------------------------------------------------------ постройки в полёте

	private static void scanBuildsBelow(ClientLevel lvl, LocalPlayer p) {
		Vec3 look = p.getViewVector(1f);
		// Смотрим вперёд-вниз: сетка точек впереди по курсу.
		int builtBlocks = 0;
		boolean village = false;
		BlockPos center = null;
		for (int fx = 4; fx <= 28; fx += 4) {
			for (int sx = -12; sx <= 12; sx += 4) {
				double wx = p.getX() + look.x * fx - look.z * sx;
				double wz = p.getZ() + look.z * fx + look.x * sx;
				BlockPos top = surface(lvl, BlockPos.containing(wx, p.getY(), wz), 48);
				if (top == null) continue;
				for (int dy = 0; dy >= -3; dy--) {
					String id = BuiltInRegistries.BLOCK.getKey(lvl.getBlockState(top.offset(0, dy, 0)).getBlock()).getPath();
					if (id.equals("bell")) village = true;
					if (BUILD_HINTS.stream().anyMatch(id::contains)) {
						builtBlocks++;
						if (center == null) center = top;
						break;
					}
				}
			}
		}
		if (builtBlocks < 5 || center == null) return;
		long key = (((long) (center.getX() >> 6)) << 32) ^ (center.getZ() >> 6 & 0xffffffffL);
		long now = System.currentTimeMillis();
		if (now - SEEN_BUILDS.getOrDefault(key, 0L) < 600_000) {
			lookBuildTicks = 40;
			return;
		}
		SEEN_BUILDS.put(key, now);
		lookBuildTicks = 80;
		PetEvents.trigger(village ? "see_village" : "see_build", 400);
	}

	/** Верхний непустой блок в колонке ниже игрока. */
	private static BlockPos surface(ClientLevel lvl, BlockPos from, int depth) {
		BlockPos p = from;
		for (int i = 0; i < depth && p.getY() > lvl.getMinY(); i++) {
			if (!lvl.getBlockState(p).isAir()) return p;
			p = p.below();
		}
		return null;
	}

	// ------------------------------------------------------------------ для ИИ и вопросов

	/** Короткое описание окружения (для ИИ и ответа «что вокруг?»). */
	public static String describe() {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		if (p == null || mc.level == null) return "";
		StringBuilder sb = new StringBuilder();
		String dim = mc.level.dimension() == Level.NETHER ? "Незер" : mc.level.dimension() == Level.END ? "Энд" : "обычный мир";
		sb.append("Измерение: ").append(dim).append(". ");
		boolean sky = mc.level.canSeeSky(p.blockPosition().above());
		sb.append(sky ? "Под открытым небом" : (p.getY() < 50 ? "Под землёй, в пещере или шахте" : "Под крышей")).append(". ");
		if (p.isFallFlying()) sb.append("Летим на элитрах. ");
		else if (p.isInWater()) sb.append("Игрок в воде. ");
		if (p.getVehicle() != null) sb.append("Игрок едет на чём-то. ");
		if (!summary.isEmpty()) sb.append("Рядом: ").append(summary).append(". ");
		int players = 0;
		for (Player o : mc.level.players()) if (o != p && o.distanceTo(p) < 32) players++;
		if (players > 0) sb.append("Игроков рядом: ").append(players).append(". ");
		return sb.toString().strip();
	}

	/** Ответ на «что вокруг?». */
	public static String answer() {
		String d = describe();
		return d.isEmpty() ? "Ничего особенного не вижу." : "Смотрю вокруг... " + d;
	}
}
