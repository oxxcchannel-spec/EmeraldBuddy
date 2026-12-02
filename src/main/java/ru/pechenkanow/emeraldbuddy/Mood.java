package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;

/**
 * Настроение (0..100) и «голод по опыту» (0..100).
 * Плюс ветвящийся характер: часто гладишь — становится ласковым, часто роняешь в воду — ворчливым.
 */
public final class Mood {
	private static int tickCounter;
	private static int lastPatTick;

	private Mood() {}

	public static int mood() { return PetConfig.get().mood; }
	public static int hunger() { return PetConfig.get().hunger; }

	public static boolean happy() { return mood() >= 75; }
	public static boolean sad() { return mood() <= 25; }
	public static boolean hungry() { return hunger() >= 70; }

	public static void change(int delta) {
		PetConfig c = PetConfig.get();
		c.mood = Math.max(0, Math.min(100, c.mood + delta));
	}

	public static void feed(int amount) {
		PetConfig c = PetConfig.get();
		c.hunger = Math.max(0, c.hunger - amount);
		change(3);
	}

	public static void tick(Minecraft mc) {
		tickCounter++;
		PetConfig c = PetConfig.get();
		// Раз в минуту: немного проголодался, давно не гладили — грустнее.
		if (tickCounter % 1200 == 0) {
			c.hunger = Math.min(100, c.hunger + 2);
			if (tickCounter - lastPatTick > 24000) change(-2);
			if (hungry()) change(-1);
			PetConfig.save();
		}
		if (tickCounter % 2400 == 600) {
			if (hungry()) PetEvents.trigger("hungry", 6000);
			else if (sad()) PetEvents.trigger("sad", 6000);
		}
	}

	public static void onPat() {
		lastPatTick = tickCounter;
		PetConfig c = PetConfig.get();
		c.pats++;
		change(8);
		evolve();
		PetConfig.save();
	}

	public static void onDrowned() {
		PetConfig c = PetConfig.get();
		c.drownings++;
		change(-10);
		evolve();
		PetConfig.save();
	}

	public static void onRescued() {
		change(6);
	}

	/** Яркость свечения: счастливый сияет сильнее, грустный тусклее. */
	public static int glow() {
		int m = mood();
		if (m >= 85) return 12;
		if (m >= 60) return 8;
		if (m >= 30) return 5;
		return 2;
	}

	private static void evolve() {
		PetConfig c = PetConfig.get();
		if (!c.evolvingPersonality) return;
		Personality cur = c.personality();
		if (cur == Personality.CUSTOM) return;
		Personality next = null;
		if (c.pats >= 30 && c.pats >= c.drownings * 6 && cur != Personality.AFFECTIONATE && cur != Personality.SHY) {
			next = Personality.AFFECTIONATE;
		} else if (c.drownings >= 6 && c.drownings * 4 > c.pats && cur != Personality.GRUMPY) {
			next = Personality.GRUMPY;
		}
		if (next != null) {
			c.personality = next.id;
			// Счётчики сбрасываем частично, чтобы характер не прыгал туда-сюда.
			c.pats /= 2;
			c.drownings /= 2;
			Brain.clearHistory();
			PetEvents.trigger(next == Personality.GRUMPY ? "became_grumpy" : "became_affectionate", 0);
		}
	}

	public static String describe() {
		String m = mood() >= 75 ? "счастлив" : mood() >= 45 ? "в порядке" : mood() >= 25 ? "грустит" : "очень грустит";
		String h = hunger() >= 70 ? "голоден (хочет опыта)" : hunger() >= 40 ? "немного проголодался" : "сыт";
		return m + ", " + h;
	}
}
