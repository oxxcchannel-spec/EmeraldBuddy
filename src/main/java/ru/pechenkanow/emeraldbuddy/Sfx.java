package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Локальные звуки (слышишь только ты). Берём ванильные звуки по id. */
public final class Sfx {
	public static final String XP = "entity.experience_orb.pickup";
	public static final String LEVEL_UP = "entity.player.levelup";
	public static final String STONE_BREAK = "block.stone.break";
	public static final String STONE_HIT = "block.stone.hit";
	public static final String DEEPSLATE_BREAK = "block.deepslate.break";
	public static final String STONE_STEP = "block.stone.step";
	public static final String CHIME = "block.amethyst_block.chime";
	public static final String SPLASH = "entity.generic.splash";
	public static final String POP = "entity.item.pickup";
	public static final String BURN = "entity.generic.burn";
	public static final String SIZZLE = "block.lava.extinguish";

	private static final Map<String, SoundEvent> CACHE = new HashMap<>();

	private Sfx() {}

	public static void play(ClientLevel level, Vec3 at, String id, float volume, float pitch) {
		if (level == null || at == null) return;
		SoundEvent ev = CACHE.computeIfAbsent(id, k -> SoundEvent.createVariableRangeEvent(Identifier.withDefaultNamespace(k)));
		level.playLocalSound(at.x, at.y, at.z, ev, SoundSource.NEUTRAL, volume, pitch, false);
	}

	/** Один «слог» речи изумруда: звон опыта или звук добычи руды. */
	public static void talkBlip(ClientLevel level, Vec3 at, Personality p) {
		String mode = PetConfig.get().talkSounds;
		if ("off".equals(mode)) return;
		ThreadLocalRandom r = ThreadLocalRandom.current();
		boolean ore = switch (mode) {
			case "xp" -> false;
			case "ore" -> true;
			default -> r.nextFloat() < 0.3f;
		};
		float jitter = 0.85f + r.nextFloat() * 0.35f;
		if (ore) {
			play(level, at, r.nextBoolean() ? STONE_HIT : DEEPSLATE_BREAK, 0.25f * p.volume, 1.3f * p.pitch * jitter);
		} else {
			play(level, at, XP, 0.12f * p.volume, 1.1f * p.pitch * jitter);
		}
	}

	/** Звук «добычи изумруда» — когда питомец радуется. */
	public static void happy(ClientLevel level, Vec3 at) {
		play(level, at, STONE_BREAK, 0.4f, 1.2f);
		play(level, at, XP, 0.3f, 1.4f);
	}
}
