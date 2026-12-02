package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** Видимые эмоции: мордочка на изумруде + частицы над ним. */
public final class Emotion {
	public enum Kind {
		NEUTRAL("спокойно"), HAPPY("радость"), SAD("грусть"), ANGRY("злость"), SURPRISED("удивление"),
		LOVE("любовь"), SCARED("страх"), SLEEPY("сонный"), THINKING("думает"), PROUD("гордость");

		public final String ru;

		Kind(String ru) {
			this.ru = ru;
		}
	}

	private static Kind kind = Kind.NEUTRAL;
	private static int ticks;
	private static int age;

	private Emotion() {}

	public static Kind current() {
		return kind;
	}

	/** Показать эмоцию на время (в тиках). */
	public static void set(Kind k, int duration) {
		if (k == null) return;
		kind = k;
		ticks = duration;
		burst(k);
	}

	/** Эмоция по слову (из ответа ИИ: [эмоция: радость]). */
	public static Kind parse(String word) {
		String w = word.toLowerCase(Locale.ROOT).strip();
		for (Kind k : Kind.values()) {
			if (w.startsWith(k.ru.substring(0, Math.min(4, k.ru.length())))) return k;
		}
		if (w.startsWith("рад") || w.startsWith("вес") || w.startsWith("счаст")) return Kind.HAPPY;
		if (w.startsWith("груст") || w.startsWith("печал")) return Kind.SAD;
		if (w.startsWith("зл") || w.startsWith("серд") || w.startsWith("обид")) return Kind.ANGRY;
		if (w.startsWith("удив")) return Kind.SURPRISED;
		if (w.startsWith("люб") || w.startsWith("неж")) return Kind.LOVE;
		if (w.startsWith("страх") || w.startsWith("испуг")) return Kind.SCARED;
		if (w.startsWith("сон") || w.startsWith("уста")) return Kind.SLEEPY;
		if (w.startsWith("горд")) return Kind.PROUD;
		return Kind.NEUTRAL;
	}

	/** Какая эмоция подходит к событию. */
	public static Kind forEvent(String key) {
		return switch (key) {
			case "pat", "praised", "became_affectionate", "forgive", "comfort", "xp_eat" -> Kind.LOVE;
			case "see_build", "see_village", "see_diamond", "see_emerald", "see_debris", "portal_arrive", "portal_enter", "hiccup", "player_sneak", "ai_connected" -> Kind.SURPRISED;
			case "thunder", "thunder_close", "drowning", "lava", "lava_burn", "see_hostile", "heights", "danger_lava", "danger_cliff", "creeper", "water_fear", "end_enter", "shoulder_underwater" -> Kind.SCARED;
			case "kill_cute", "kill_villager", "kill_golem", "player_died", "sad", "hungry", "low_health", "insulted" -> Kind.SAD;
			case "jealous", "jealous_emerald", "became_grumpy" -> Kind.ANGRY;
			case "kill_hostile", "level_up", "rescued" -> Kind.PROUD;
			case "xp_chase", "xp_pounce", "see_mob", "hello", "shoulder", "out_of_pocket", "follow", "boat_in", "elytra_shoulder", "player_near", "player_friend", "outfit", "xp_steal" -> Kind.HAPPY;
			case "sleep", "fall_asleep", "bored" -> Kind.SLEEPY;
			case "nether_hot", "nether_enter" -> Kind.SCARED;
			default -> null;
		};
	}

	public static void tick(Minecraft mc) {
		age++;
		EmeraldPet pet = EmeraldBuddyClient.pet();
		if (pet != null) {
			// Базовое состояние, когда нет «свежей» эмоции.
			if (ticks > 0) {
				ticks--;
			} else {
				Kind base = pet.isSleeping() ? Kind.SLEEPY : pet.sulkTicks > 0 ? Kind.ANGRY : pet.shiverTicks > 0 || pet.inFluid ? Kind.SCARED
						: Talker.isThinking() ? Kind.THINKING : Mood.sad() ? Kind.SAD : Mood.happy() ? Kind.HAPPY : Kind.NEUTRAL;
				kind = base;
			}
			// Иногда частицы, пока эмоция держится.
			if (ticks > 0 && age % 30 == 0) particles(mc.level, pet, kind, 1);
		}
	}

	private static void burst(Kind k) {
		Minecraft mc = Minecraft.getInstance();
		EmeraldPet pet = EmeraldBuddyClient.pet();
		if (pet != null && mc.level != null) particles(mc.level, pet, k, 4);
	}

	private static void particles(ClientLevel lvl, EmeraldPet pet, Kind k, int count) {
		if (lvl == null || pet.mode == EmeraldPet.Mode.POCKET) return;
		ParticleOptions p = switch (k) {
			case HAPPY, PROUD -> ParticleTypes.HAPPY_VILLAGER;
			case LOVE -> ParticleTypes.HEART;
			case ANGRY -> ParticleTypes.ANGRY_VILLAGER;
			case SAD -> ParticleTypes.FALLING_WATER;
			case SURPRISED -> ParticleTypes.CRIT;
			case SCARED -> ParticleTypes.SMOKE;
			case SLEEPY -> ParticleTypes.CLOUD;
			default -> null;
		};
		if (p == null) return;
		Vec3 c = pet.soundPos();
		double up = pet.isInWorld() ? 0.6 : 0.4;
		ThreadLocalRandom r = ThreadLocalRandom.current();
		for (int i = 0; i < count; i++) {
			lvl.addParticle(p, c.x + (r.nextDouble() - 0.5) * 0.4, c.y + up + r.nextDouble() * 0.2, c.z + (r.nextDouble() - 0.5) * 0.4, 0, 0.02, 0);
		}
	}

	/** Моргает ли сейчас (каждые ~4 с на 3 тика). */
	public static boolean blinking() {
		return age % 80 < 3;
	}

	public static int age() {
		return age;
	}
}
