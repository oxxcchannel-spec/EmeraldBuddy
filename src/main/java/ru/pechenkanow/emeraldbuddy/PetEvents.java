package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/** Питомец замечает, что происходит вокруг, и комментирует. */
public final class PetEvents {
	private static final Map<String, Long> COOLDOWNS = new HashMap<>();
	/** Минимальная пауза между любыми «самостоятельными» репликами. */
	private static long lastAnyTalk;
	private static final Set<BlockPos> SEEN_ORES = new LinkedHashSet<>();
	private static final Set<Integer> SEEN_BOLTS = new HashSet<>();

	private static boolean wasThundering, wasFlying, wasLowHealth, wasDead, wasSwimming, wasUnderwater;
	private static int lastLevel = -1;
	private static int lastTotalXp = -1;
	private static int jealousTicks, sprintTicks;
	private static String jealousItem = "";
	/** id сущности → тик, когда игрок её ударил. */
	private static final Map<Integer, Long> ATTACKED = new HashMap<>();
	private static final Set<String> HOSTILE = Set.of("zombie", "husk", "drowned", "skeleton", "stray", "bogged", "spider", "cave_spider",
			"creeper", "enderman", "witch", "slime", "phantom", "pillager", "vindicator", "evoker", "ravager", "blaze", "ghast",
			"piglin_brute", "hoglin", "zoglin", "warden", "silverfish", "endermite", "wither_skeleton", "magma_cube", "guardian",
			"elder_guardian", "breeze", "vex", "shulker", "zombie_villager", "creaking");
	private static final Set<String> CUTE = Set.of("chicken", "cow", "pig", "sheep", "rabbit", "fox", "cat", "wolf", "parrot", "horse",
			"donkey", "llama", "bee", "axolotl", "frog", "turtle", "panda", "mooshroom", "goat", "camel", "sniffer", "armadillo",
			"ocelot", "squid", "glow_squid", "dolphin", "polar_bear", "strider", "allay", "happy_ghast", "cod", "salmon", "tropical_fish");
	private static final Set<String> JEALOUS_ITEMS = Set.of("diamond", "emerald", "diamond_block", "emerald_block", "amethyst_shard");
	private static ClientLevel lastWorld;

	private PetEvents() {}

	/**
	 * Сказать реплику события. cooldownTicks — сколько тиков не повторять ЭТО событие.
	 * Важные реплики (cooldown 0) говорятся всегда.
	 */
	public static void trigger(String key, int cooldownTicks) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) return;
		long now = mc.level.getGameTime();
		if (cooldownTicks > 0) {
			PetConfig cfg = PetConfig.get();
			// «Не болтай» / «помолчи N минут» — самостоятельные реплики не говорим (важные — всё равно).
			if (cfg.chattiness == 0 || Behavior.muted()) {
				Emotion.Kind k = Emotion.forEvent(key);
				if (k != null) Emotion.set(k, 80); // эмоцию всё равно видно на мордочке
				return;
			}
			Long until = COOLDOWNS.get(key);
			if (until != null && now < until) return;
			// Не болтать без умолку: между самостоятельными репликами минимум 20 с (у болтуна 8 с).
			int gap = cfg.chattiness == 2 ? 160 : 400;
			if (now - lastAnyTalk < gap) return;
			// Не перебивать себя и разговор с игроком.
			if (Talker.isBusy() || Talker.inConversation()) return;
			// Обычный питомец говорит не про каждое мелкое событие.
			if (cfg.chattiness == 1 && cooldownTicks < 1200 && java.util.concurrent.ThreadLocalRandom.current().nextInt(100) < 35) {
				COOLDOWNS.put(key, now + cooldownTicks);
				return;
			}
			COOLDOWNS.put(key, now + cooldownTicks);
		}
		lastAnyTalk = now;
		Talker.sayAuto(key);
	}

	private static void triggerWith(String key, int cooldownTicks, String dir) {
		Brain.setDirection(dir);
		trigger(key, cooldownTicks);
		Brain.setDirection("");
	}

	public static void tick(Minecraft mc, EmeraldPet pet) {
		LocalPlayer p = mc.player;
		ClientLevel lvl = mc.level;
		if (p == null || lvl == null || pet == null) return;
		if (lvl != lastWorld) {
			lastWorld = lvl;
			SEEN_ORES.clear();
			SEEN_BOLTS.clear();
			wasThundering = lvl.isThundering();
			lastLevel = p.experienceLevel;
			ATTACKED.clear();
			if (lvl.dimension() == Level.NETHER) trigger("nether_enter", 0);
			else if (lvl.dimension() == Level.END) trigger("end_enter", 0);
		}
		if (!PetConfig.get().events) return;
		boolean pocket = pet.mode == EmeraldPet.Mode.POCKET;
		boolean shoulder = pet.mode == EmeraldPet.Mode.SHOULDER;
		int t = pet.age;

		// --- Смерть ---
		boolean dead = p.isDeadOrDying();
		if (dead && !wasDead) {
			trigger("player_died", 0);
			Journal.addDeath();
		}
		wasDead = dead;
		if (dead) return;

		// --- Гром / гроза ---
		boolean thunder = lvl.isThundering();
		if (thunder && !wasThundering) trigger("storm_start", 2400);
		wasThundering = thunder;
		if (t % 5 == 0) {
			for (Entity e : lvl.entitiesForRendering()) {
				if (!"minecraft:lightning_bolt".equals(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString())) continue;
				if (SEEN_BOLTS.add(e.getId()) && e.distanceTo(p) < 96) {
					trigger(e.distanceTo(p) < 20 ? "thunder_close" : "thunder", 200);
				}
			}
			if (SEEN_BOLTS.size() > 200) SEEN_BOLTS.clear();
		}

		// --- Элитры ---
		boolean flying = p.isFallFlying();
		if (flying && !wasFlying) {
			trigger(shoulder ? "elytra_shoulder" : pocket ? "elytra_pocket" : "elytra", 600);
		}
		wasFlying = flying;

		// --- Игрок плавает, а питомец ждёт на берегу ---
		boolean swimming = p.isInWater() && !p.onGround();
		if (swimming && !wasSwimming && pet.isInWorld() && !pet.inFluid) trigger("wait_shore", 1200);
		wasSwimming = swimming;
		boolean underwater = p.isUnderWater();
		if (underwater && !wasUnderwater && shoulder) trigger("shoulder_underwater", 1200);
		wasUnderwater = underwater;

		// --- Мало здоровья ---
		boolean low = p.getHealth() <= 6f;
		if (low && !wasLowHealth) trigger("low_health", 600);
		wasLowHealth = low;

		// --- Новый уровень ---
		if (lastLevel >= 0 && p.experienceLevel > lastLevel) {
			Journal.addLevel();
			trigger("level_up", 200);
			Sfx.play(lvl, pet.soundPos(), Sfx.LEVEL_UP, 0.25f, 1.6f);
		}
		lastLevel = p.experienceLevel;

		// --- Крипер рядом ---
		if (t % 10 == 0) {
			for (Entity e : lvl.entitiesForRendering()) {
				if (e.distanceTo(p) < 6 && "minecraft:creeper".equals(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString())) {
					triggerWith("creeper", 400, direction(p, e.position()));
					break;
				}
			}
		}

		// --- Ценная руда в поле зрения ---
		if (t % 20 == 0) scanOres(lvl, p);

		tickJealousy(p, pet);
		tickHeights(lvl, p, pet);
		tickKills(lvl);
		tickXp(lvl, p, pet);
		tickHiccups(lvl, p, pet);
		if (t % 4 == 0) tickDanger(lvl, p);
		if (t % 40 == 0) tickChores(p);
		if (lvl.dimension() == Level.NETHER && t % 6000 == 3000) trigger("nether_hot", 6000);
	}

	// ------------------------------------------------------------------ ревность

	private static void tickJealousy(LocalPlayer p, EmeraldPet pet) {
		ItemStack hand = p.getMainHandItem();
		String id = hand.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(hand.getItem()).getPath();
		if (!JEALOUS_ITEMS.contains(id)) {
			jealousTicks = 0;
			return;
		}
		if (!id.equals(jealousItem)) {
			jealousItem = id;
			jealousTicks = 0;
		}
		if (++jealousTicks == 300) { // 15 секунд любуешься чужим камнем
			pet.sulkTicks = 600;
			Mood.change(-5);
			trigger(id.contains("emerald") ? "jealous_emerald" : "jealous", 6000);
		}
	}

	// ------------------------------------------------------------------ страх высоты

	private static void tickHeights(ClientLevel lvl, LocalPlayer p, EmeraldPet pet) {
		if (!pet.onShoulder() || !p.onGround() || pet.age % 5 != 0) return;
		Vec3 look = p.getViewVector(1f);
		double len = Math.sqrt(look.x * look.x + look.z * look.z);
		if (len < 0.01) return;
		boolean edge = false;
		for (double step : new double[]{0.9, 1.5}) {
			BlockPos ahead = BlockPos.containing(p.getX() + look.x / len * step, p.getY() - 0.5, p.getZ() + look.z / len * step);
			if (dropDepth(lvl, ahead) >= 8) edge = true;
		}
		if (edge) {
			pet.shiverTicks = 40;
			trigger("heights", 900);
		}
	}

	private static int dropDepth(ClientLevel lvl, BlockPos start) {
		int depth = 0;
		BlockPos pos = start;
		while (depth < 12) {
			BlockState s = lvl.getBlockState(pos);
			if (!s.getCollisionShape(lvl, pos).isEmpty() || !s.getFluidState().isEmpty()) return depth;
			pos = pos.below();
			depth++;
		}
		return depth;
	}

	// ------------------------------------------------------------------ убийства мобов

	public static void onAttack(Entity e) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level != null) ATTACKED.put(e.getId(), mc.level.getGameTime());
	}

	private static void tickKills(ClientLevel lvl) {
		if (ATTACKED.isEmpty()) return;
		long now = lvl.getGameTime();
		Iterator<Map.Entry<Integer, Long>> it = ATTACKED.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<Integer, Long> en = it.next();
			if (now - en.getValue() > 60) {
				it.remove();
				continue;
			}
			Entity e = lvl.getEntity(en.getKey());
			if (e instanceof LivingEntity le && le.isDeadOrDying()) {
				it.remove();
				Journal.addKill();
				String type = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
				if (type.equals("villager") || type.equals("wandering_trader")) trigger("kill_villager", 0);
				else if (type.equals("iron_golem")) trigger("kill_golem", 0);
				else if (CUTE.contains(type)) trigger("kill_cute", 200);
				else if (HOSTILE.contains(type)) trigger("kill_hostile", 300);
			}
		}
	}

	// ------------------------------------------------------------------ опыт

	private static void tickXp(ClientLevel lvl, LocalPlayer p, EmeraldPet pet) {
		int total = p.totalExperience;
		if (lastTotalXp >= 0 && total > lastTotalXp && total - lastTotalXp < 50) {
			java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
			if (Mood.hungry() && r.nextInt(2) == 0) {
				Mood.feed(35);
				Sfx.play(lvl, pet.soundPos(), Sfx.XP, 0.5f, 0.7f);
				trigger("xp_eat", 400);
			} else if (r.nextInt(8) == 0) {
				Mood.feed(10);
				Sfx.play(lvl, pet.soundPos(), Sfx.XP, 0.5f, 1.9f);
				trigger("xp_steal", 2400);
			}
		}
		lastTotalXp = total;
	}

	// ------------------------------------------------------------------ икота

	private static void tickHiccups(ClientLevel lvl, LocalPlayer p, EmeraldPet pet) {
		if (pet.onShoulder() && p.isSprinting()) sprintTicks++;
		else sprintTicks = Math.max(0, sprintTicks - 2);
		if (sprintTicks > 400 && pet.hiccupTicks == 0) {
			pet.hiccupTicks = 300;
			sprintTicks = 0;
			trigger("hiccup", 3000);
		}
		if (pet.hiccupTicks > 0 && pet.hiccupTicks % 30 == 25) {
			Sfx.play(lvl, pet.soundPos(), Sfx.XP, 0.4f, 0.55f);
			Sfx.play(lvl, pet.soundPos(), Sfx.STONE_HIT, 0.3f, 1.8f);
		}
	}

	// ------------------------------------------------------------------ опасность

	private static void tickDanger(ClientLevel lvl, LocalPlayer p) {
		if (!p.onGround() || p.isShiftKeyDown() || p.getDeltaMovement().horizontalDistance() < 0.05) return;
		Vec3 m = p.getDeltaMovement();
		double len = m.horizontalDistance();
		for (double step : new double[]{1.0, 2.0}) {
			double ax = p.getX() + m.x / len * step, az = p.getZ() + m.z / len * step;
			BlockPos feet = BlockPos.containing(ax, p.getY(), az);
			BlockPos below = feet.below();
			if (isLava(lvl, feet) || isLava(lvl, below)) {
				trigger("danger_lava", 200);
				return;
			}
			if (step == 1.0 && dropDepth(lvl, below) >= 5 && lvl.getMaxLocalRawBrightness(feet) <= 4) {
				trigger("danger_cliff", 400);
				return;
			}
		}
	}

	private static boolean isLava(ClientLevel lvl, BlockPos pos) {
		return lvl.getFluidState(pos).is(net.minecraft.tags.FluidTags.LAVA);
	}

	// ------------------------------------------------------------------ бытовые напоминания

	private static void tickChores(LocalPlayer p) {
		ItemStack hand = p.getMainHandItem();
		if (!hand.isEmpty() && hand.isDamageableItem()) {
			int left = hand.getMaxDamage() - hand.getDamageValue();
			if (left <= Math.max(5, hand.getMaxDamage() / 20)) trigger("tool_breaking", 2400);
		}
		if (p.getInventory().getFreeSlot() == -1) trigger("inventory_full", 6000);
	}

	private static void scanOres(ClientLevel lvl, LocalPlayer p) {
		BlockPos c = p.blockPosition();
		int r = 7;
		BlockPos best = null;
		String bestKey = null;
		double bestD = Double.MAX_VALUE;
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
		for (int dx = -r; dx <= r; dx++) {
			for (int dy = -r; dy <= r; dy++) {
				for (int dz = -r; dz <= r; dz++) {
					m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
					String key = oreKey(lvl.getBlockState(m));
					if (key == null) continue;
					BlockPos pos = m.immutable();
					if (SEEN_ORES.contains(pos) || !exposed(lvl, pos)) continue;
					double d = pos.distSqr(c);
					if (d < bestD) {
						bestD = d;
						best = pos;
						bestKey = key;
					}
				}
			}
		}
		if (best == null) return;
		// Запоминаем всю жилу, чтобы не кричать про каждый блок.
		markVein(lvl, best, 0);
		Journal.addOre();
		while (SEEN_ORES.size() > 2000) SEEN_ORES.remove(SEEN_ORES.iterator().next());
		triggerWith(bestKey, 60, direction(p, Vec3.atCenterOf(best)));
	}

	private static void markVein(ClientLevel lvl, BlockPos pos, int depth) {
		if (depth > 12 || !SEEN_ORES.add(pos)) return;
		for (Direction d : Direction.values()) {
			BlockPos n = pos.relative(d);
			if (oreKey(lvl.getBlockState(n)) != null) markVein(lvl, n, depth + 1);
		}
	}

	private static String oreKey(BlockState s) {
		if (is(s, Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE)) return "see_diamond";
		if (is(s, Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE)) return "see_emerald";
		if (is(s, Blocks.ANCIENT_DEBRIS)) return "see_debris";
		return null;
	}

	private static boolean is(BlockState s, Block... blocks) {
		for (Block b : blocks) if (s.is(b)) return true;
		return false;
	}

	/** Руду видно, если рядом есть воздух или жидкость. */
	private static boolean exposed(ClientLevel lvl, BlockPos pos) {
		for (Direction d : Direction.values()) {
			BlockPos n = pos.relative(d);
			BlockState s = lvl.getBlockState(n);
			if (s.isAir() || !s.getFluidState().isEmpty()) return true;
		}
		return false;
	}

	/** «впереди», «слева», «внизу справа»... относительно взгляда игрока. */
	static String direction(LocalPlayer p, Vec3 target) {
		Vec3 rel = target.subtract(p.getEyePosition());
		Vec3 look = p.getViewVector(1f);
		double fx = look.x, fz = look.z;
		double len = Math.sqrt(fx * fx + fz * fz);
		if (len < 1e-4) {
			fx = -Math.sin(Math.toRadians(p.getYRot()));
			fz = Math.cos(Math.toRadians(p.getYRot()));
			len = 1;
		}
		fx /= len;
		fz /= len;
		double forward = rel.x * fx + rel.z * fz;
		double right = rel.x * -fz + rel.z * fx;
		String h = Math.abs(forward) >= Math.abs(right)
				? (forward >= 0 ? "впереди" : "сзади")
				: (right >= 0 ? "справа" : "слева");
		if (rel.y < -2.5) return "внизу, " + h;
		if (rel.y > 2.5) return "наверху, " + h;
		return h;
	}
}
