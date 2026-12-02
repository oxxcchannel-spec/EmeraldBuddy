package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** Питомец сам заводит разговор: задаёт вопрос и реагирует на ответ (и запоминает его). */
public final class Conversation {
	/** {вопрос, что запомнить ("%s" — ответ игрока), реакция ("%s" — ответ)}. */
	private static final String[][] OPENERS = {
			{"Слушай, а какой у тебя любимый моб?", "любимый моб — %s", "%s? Хороший выбор! Но я всё равно милее."},
			{"Что будем строить дальше?", "хочет построить: %s", "%s — звучит здорово! Я помогу... морально."},
			{"Какая у тебя любимая еда в Minecraft?", "любимая еда в игре — %s", "%s? Ммм! Жаль, я ем только опыт."},
			{"Ты больше любишь день или ночь?", "больше любит %s", "Понятно, %s! А я люблю, когда ты рядом."},
			{"Как прошёл твой день в настоящем мире?", null, "Спасибо, что рассказал! Я рад, что ты тут, со мной."},
			{"Какой самый крутой предмет ты нашёл?", "самая крутая находка — %s", "Ого, %s! Вот это удача!"},
			{"Если бы ты мог стать любым блоком, каким бы стал?", null, "%s? Ха! А я бы остался изумрудом."},
			{"Ты когда-нибудь находил алмазы с первой попытки?", null, "Хе-хе! В следующий раз я помогу искать."},
			{"Какую музыку ты любишь слушать?", "любит музыку: %s", "%s — надо будет послушать! Если найду уши."},
			{"Как думаешь, о чём мечтают криперы?", null, "Интересная мысль! А я думаю — об обнимашках. Взрывных."},
	};

	private static long lastSpeech = System.currentTimeMillis();
	private static int awaiting = -1;
	private static long awaitingUntil;
	private static boolean awaitingAi;
	private static int tickCounter;

	private Conversation() {}

	/** Вызывается при любой реплике питомца или игрока. */
	public static void markActivity() {
		lastSpeech = System.currentTimeMillis();
	}

	public static void tick(Minecraft mc) {
		PetConfig c = PetConfig.get();
		if (++tickCounter % 200 != 0) return;
		LocalPlayer p = mc.player;
		EmeraldPet pet = EmeraldBuddyClient.pet();
		if (p == null || pet == null || !c.startConversations || c.chattiness == 0 || Behavior.muted()) return;
		if (p.hurtTime > 0 || p.isFallFlying() || p.isUnderWater() || mc.gui.screen() != null || pet.isSleeping()) return;
		long quiet = System.currentTimeMillis() - lastSpeech;
		long need = c.chattiness == 2 ? 120_000 : 300_000; // 2 или 5 минут тишины
		if (quiet < need || ThreadLocalRandom.current().nextInt(3) != 0) return;
		start();
	}

	public static void start() {
		markActivity();
		if (AiConnector.current() != null && ThreadLocalRandom.current().nextBoolean()) {
			awaitingAi = true;
			awaitingUntil = System.currentTimeMillis() + 120_000;
			Brain.aiOpener();
			return;
		}
		awaiting = ThreadLocalRandom.current().nextInt(OPENERS.length);
		awaitingUntil = System.currentTimeMillis() + 120_000;
		Emotion.set(Emotion.Kind.THINKING, 60);
		Talker.say(OPENERS[awaiting][0]);
	}

	/** Если питомец ждёт ответа на свой вопрос — обработать. null — не ждёт. */
	public static String handleAnswer(String answer) {
		if (System.currentTimeMillis() > awaitingUntil) {
			awaiting = -1;
			awaitingAi = false;
			return null;
		}
		if (awaitingAi) {
			awaitingAi = false;
			return null; // ответит ИИ, он помнит свой вопрос в истории
		}
		if (awaiting < 0) return null;
		String[] o = OPENERS[awaiting];
		awaiting = -1;
		String a = shorten(answer);
		if (o[1] != null && !a.isEmpty()) Behavior.addFact(String.format(o[1], a));
		Emotion.set(Emotion.Kind.HAPPY, 60);
		Mood.change(3);
		return String.format(o[2], capitalize(a));
	}

	/** «Мой любимый моб — это лиса» → «лиса». */
	private static String shorten(String s) {
		String t = s.toLowerCase(Locale.ROOT).strip().replaceAll("[!?.]+$", "");
		t = t.replaceFirst("^(мой|моя|мое|мои|я люблю|я бы стал|наверное|думаю|ну|я|люблю)\\s+", "");
		t = t.replaceFirst("^(любим(ый|ая|ое|ые)\\s+\\S+\\s+)?(это|—|-)\\s+", "");
		if (t.length() > 40) t = t.substring(0, 40);
		return t.strip();
	}

	private static String capitalize(String s) {
		return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}
}
