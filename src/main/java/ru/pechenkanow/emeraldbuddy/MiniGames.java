package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** Прятки, «угадай число» и загадки. */
public final class MiniGames {
	private enum Game { NONE, HIDE, NUMBER, RIDDLE }

	private static Game game = Game.NONE;
	private static int secret, tries;
	private static int riddle;
	private static int hideTicks;
	private static EmeraldPet.Mode modeBeforeHide;

	private static final String[][] RIDDLES = {
			{"Зелёный, шипит и не любит обниматься. Кто это?", "крипер"},
			{"Высокий, чёрный, телепортируется и не любит, когда на него смотрят. Кто?", "эндермен"},
			{"Из меня делают кирку, которая ломается быстрее всех. Что я?", "дерево", "доск"},
			{"Меня меняют у жителей, и я очень похож на рассказчика загадки. Что я?", "изумруд"},
			{"Ставишь на ночь — и утро наступает быстрее. Что это?", "кровать"},
			{"Фиолетовая рамка из чёрных блоков ведёт в жаркий мир. Что это?", "портал"},
			{"Без меня не скрафтить ни один инструмент, хотя я просто деревяшка. Что я?", "палка"},
			{"Пиглины от меня без ума. Что это?", "золот"},
			{"Летаю без крыльев, но с ракетами. Что у меня на спине?", "элитр"},
			{"Ем траву, даю шерсть. Кто я?", "овц"},
	};

	private MiniGames() {}

	public static boolean active() {
		return game != Game.NONE;
	}

	/** Перехватывает вопрос, если идёт игра или игрок предлагает сыграть. */
	public static String handle(String question) {
		String q = question.toLowerCase(Locale.ROOT).replace('ё', 'е').strip();
		if (q.contains("сдаюсь") || q.contains("стоп игра") || q.contains("хватит играть")) {
			return stop(true);
		}
		switch (game) {
			case NUMBER -> {
				String digits = q.replaceAll("[^0-9]", "");
				if (digits.isEmpty()) break;
				int n = Integer.parseInt(digits.length() > 3 ? digits.substring(0, 3) : digits);
				tries++;
				if (n == secret) {
					game = Game.NONE;
					win();
					return "Угадал! Это " + secret + ", с " + tries + "-й попытки!";
				}
				return n < secret ? "Больше!" : "Меньше!";
			}
			case RIDDLE -> {
				String[] r = RIDDLES[riddle];
				for (int i = 1; i < r.length; i++) {
					if (q.contains(r[i])) {
						game = Game.NONE;
						win();
						return "Правильно! Ты умный!";
					}
				}
				return "Не-а! Попробуй ещё или скажи «сдаюсь».";
			}
			case HIDE -> {
				if (q.contains("где ты") || q.contains("подскаж")) return hint();
			}
			default -> {}
		}
		if (q.contains("прятк")) return startHide();
		if (q.contains("угадай число") || q.contains("сыграем в число") || q.contains("загадай число")) {
			game = Game.NUMBER;
			secret = 1 + ThreadLocalRandom.current().nextInt(100);
			tries = 0;
			return "Я загадал число от 1 до 100. Угадывай!";
		}
		if (q.contains("загадк")) {
			game = Game.RIDDLE;
			riddle = ThreadLocalRandom.current().nextInt(RIDDLES.length);
			return RIDDLES[riddle][0];
		}
		if (q.contains("давай поиграем") || q.contains("поиграем") || q.contains("сыграем")) {
			return "Во что? Прятки, угадай число или загадки!";
		}
		return null;
	}

	private static String startHide() {
		Minecraft mc = Minecraft.getInstance();
		EmeraldPet pet = EmeraldBuddyClient.pet();
		LocalPlayer p = mc.player;
		if (pet == null || p == null) return null;
		Vec3 spot = pet.findHidingSpot(p);
		if (spot == null) return "Тут негде спрятаться... Пойдём в место поинтереснее!";
		modeBeforeHide = pet.mode;
		pet.hideAt(spot);
		game = Game.HIDE;
		hideTicks = 0;
		return "Раз, два, три, четыре, пять — я иду... то есть ты иди искать!";
	}

	private static String hint() {
		EmeraldPet pet = EmeraldBuddyClient.pet();
		LocalPlayer p = Minecraft.getInstance().player;
		if (pet == null || p == null) return null;
		double d = pet.pos.distanceTo(p.position());
		String warm = d < 5 ? "Горячо!" : d < 10 ? "Тепло..." : "Холодно!";
		return warm + " Я где-то " + PetEvents.direction(p, pet.pos) + ".";
	}

	public static void tick(Minecraft mc) {
		if (game != Game.HIDE) return;
		EmeraldPet pet = EmeraldBuddyClient.pet();
		LocalPlayer p = mc.player;
		ClientLevel lvl = mc.level;
		if (pet == null || p == null || lvl == null) return;
		hideTicks++;
		if (hideTicks % 200 == 0) Sfx.play(lvl, pet.pos, Sfx.CHIME, 0.6f, 1.8f); // тихо звенит — подсказка
		if (hideTicks > 40 && pet.isLookedAt(p, 6.0)) {
			game = Game.NONE;
			pet.setMode(EmeraldPet.Mode.FOLLOW);
			win();
			Talker.say("Нашёл! Ты лучший искатель!");
			return;
		}
		if (hideTicks > 20 * 180) {
			Talker.say(stop(false));
		}
	}

	private static String stop(boolean gaveUp) {
		Game g = game;
		game = Game.NONE;
		EmeraldPet pet = EmeraldBuddyClient.pet();
		if (g == Game.HIDE && pet != null && Minecraft.getInstance().player != null) {
			pet.callToPlayer(Minecraft.getInstance().player);
			return gaveUp ? "Ха-ха, я был совсем рядом!" : "Ты меня так и не нашёл. Я сам пришёл!";
		}
		if (g == Game.NUMBER) return "Это было число " + secret + "!";
		if (g == Game.RIDDLE) return "Ответ: " + RIDDLES[riddle][1] + "...";
		return "Ладно, не играем.";
	}

	private static void win() {
		Minecraft mc = Minecraft.getInstance();
		EmeraldPet pet = EmeraldBuddyClient.pet();
		if (pet != null && mc.level != null) {
			Sfx.play(mc.level, pet.soundPos(), Sfx.LEVEL_UP, 0.4f, 1.5f);
			pet.sparkle(mc.level, ParticleTypes.HAPPY_VILLAGER);
		}
		Mood.change(10);
	}

	public static boolean isHiding() {
		return game == Game.HIDE;
	}
}
