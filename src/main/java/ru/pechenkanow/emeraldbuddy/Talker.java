package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

/**
 * Что питомец сейчас «говорит».
 * Фразы идут по очереди: питомец не перебивает сам себя, а реплики-реакции
 * не перебивают разговор с игроком.
 *
 * Приоритеты:
 *  REPLY  — ответ игроку (самое важное, всегда договаривается);
 *  URGENT — опасность (лава, обрыв, крипер) — может прервать болтовню, но не ответ;
 *  AUTO   — реакции и болтовня: если занят или идёт разговор — просто пропускаются.
 */
public final class Talker {
	public enum Priority { AUTO, URGENT, REPLY }

	private record Line(String text, boolean voice, Priority priority, long createdAt) {}

	private static final Deque<Line> QUEUE = new ArrayDeque<>();
	/** После вопроса игрока столько мс питомец не вставляет свои реплики. */
	private static final long CONVERSATION_QUIET_MS = 20_000;

	private static String text = "";
	private static Priority currentPriority = Priority.AUTO;
	private static int shown;
	private static int ticksLeft;
	private static int minTicks;
	private static boolean thinking;
	private static int thinkTicks;
	private static long lastUserSpeech;

	private Talker() {}

	/** Фраза из набора характера (реакция на событие). */
	public static void sayAuto(String key) {
		Emotion.Kind k = Emotion.forEvent(key);
		if (k != null) Emotion.set(k, 100);
		say(Brain.reaction(key), true, priorityFor(key));
	}

	/** Сказать только текстом (без голоса) — служебное. */
	public static void sayQuiet(String line) {
		say(line, false, Priority.REPLY);
	}

	/** Ответ игроку. */
	public static void say(String line) {
		say(line, true, Priority.REPLY);
	}

	public static void say(String line, boolean voice) {
		say(line, voice, Priority.REPLY);
	}

	public static void say(String line, boolean voice, Priority priority) {
		if (line == null || line.isBlank()) return;
		Line l = new Line(line.strip(), voice, priority, System.currentTimeMillis());
		boolean busy = isBusy();

		if (priority == Priority.AUTO) {
			// Не лезем в разговор и не перебиваем себя — лишняя болтовня просто не звучит.
			if (busy || inConversation() || !QUEUE.isEmpty()) return;
		}
		if (priority == Priority.URGENT) {
			// Опасность важнее болтовни: убираем ожидающие AUTO и прерываем текущую AUTO-фразу.
			QUEUE.removeIf(q -> q.priority == Priority.AUTO);
			if (busy && currentPriority == Priority.AUTO) {
				stopCurrent();
				busy = false;
			}
			if (busy) {
				QUEUE.addFirst(l);
				return;
			}
		}
		if (priority == Priority.REPLY) {
			// Ответ игроку: выбрасываем болтовню из очереди, текущую болтовню обрываем.
			QUEUE.removeIf(q -> q.priority == Priority.AUTO);
			if (busy && currentPriority == Priority.AUTO) {
				stopCurrent();
				busy = false;
			}
			if (busy) {
				QUEUE.addLast(l);
				return;
			}
		}
		start(l);
	}

	private static void start(Line l) {
		thinking = false;
		Conversation.markActivity();
		text = l.text;
		currentPriority = l.priority;
		shown = 0;
		ticksLeft = 60 + text.length() * 2;
		// Минимум, пока фразу видно «занятой»: время печати + немного прочитать.
		minTicks = Math.min(ticksLeft, text.length() / 2 + 25);
		PetConfig cfg = PetConfig.get();
		Minecraft mc = Minecraft.getInstance();
		if (l.voice) Tts.speak(text);
		if (cfg.chatLog && mc.player != null) {
			mc.player.sendSystemMessage(Component.literal("§a◆ " + cfg.name + "§7: §f" + text));
		}
	}

	private static void stopCurrent() {
		Tts.stop();
		ticksLeft = 0;
		minTicks = 0;
	}

	/** Говорит ли сейчас (печатает текст или звучит голос). */
	public static boolean isBusy() {
		return thinking || (ticksLeft > 0 && (shown < text.length() || minTicks > 0)) || Tts.speaking();
	}

	/** Идёт ли сейчас разговор с игроком. */
	public static boolean inConversation() {
		return thinking || System.currentTimeMillis() - lastUserSpeech < CONVERSATION_QUIET_MS;
	}

	/** Игрок что-то сказал/спросил — на время замолкаем со своими репликами. */
	public static void markUserSpoke() {
		lastUserSpeech = System.currentTimeMillis();
		QUEUE.removeIf(q -> q.priority == Priority.AUTO);
		if (currentPriority == Priority.AUTO && isBusy() && !thinking) stopCurrent();
	}

	public static boolean isThinking() {
		return thinking;
	}

	public static void setThinking(boolean v) {
		thinking = v;
		thinkTicks = 0;
	}

	public static void tick(Minecraft mc) {
		if (thinking) {
			thinkTicks++;
			if (thinkTicks % 12 == 0 && mc.level != null && EmeraldBuddyClient.pet() != null) {
				Sfx.play(mc.level, EmeraldBuddyClient.pet().soundPos(), Sfx.CHIME, 0.25f, 1.6f);
			}
			return;
		}
		if (minTicks > 0) minTicks--;
		// Следующая фраза из очереди — только когда договорили текущую.
		if (!isBusy() && !QUEUE.isEmpty()) {
			Iterator<Line> it = QUEUE.iterator();
			long now = System.currentTimeMillis();
			while (it.hasNext()) {
				Line l = it.next();
				// Устаревшие реплики (больше 15 с в очереди) уже не к месту.
				if (l.priority != Priority.REPLY && now - l.createdAt > 15_000) it.remove();
			}
			Line next = QUEUE.pollFirst();
			if (next != null) start(next);
		}
		if (ticksLeft <= 0) return;
		ticksLeft--;
		if (shown < text.length()) {
			int before = shown;
			shown = Math.min(text.length(), shown + 2);
			boolean letter = false;
			for (int i = before; i < shown; i++) if (Character.isLetterOrDigit(text.charAt(i))) letter = true;
			if (letter && !Tts.enabled() && mc.level != null && EmeraldBuddyClient.pet() != null) {
				Sfx.talkBlip(mc.level, EmeraldBuddyClient.pet().soundPos(), PetConfig.get().personality());
			}
		}
		// Пока звучит голос — текст не гасим.
		if (ticksLeft < 15 && Tts.speaking()) ticksLeft = 15;
	}

	/** Текст для HUD, или null если молчит. */
	public static String current() {
		if (thinking) {
			int dots = (thinkTicks / 6) % 4;
			return ".".repeat(Math.max(1, dots));
		}
		if (ticksLeft <= 0) return null;
		return text.substring(0, shown);
	}

	/** 0..1 — прозрачность при исчезновении. */
	public static float alpha() {
		if (thinking) return 1f;
		return Math.min(1f, ticksLeft / 15f);
	}

	/** Какие события настолько важны, что их надо сказать даже посреди болтовни. */
	private static Priority priorityFor(String key) {
		return switch (key) {
			case "danger_lava", "danger_cliff", "creeper", "low_health", "lava", "lava_burn", "drowning", "thunder_close", "player_died" -> Priority.URGENT;
			// Прямой отклик на действие игрока (взял на плечо, погладил...) — как ответ.
			case "shoulder", "put_down", "pocket", "out_of_pocket", "in_pocket", "stay", "follow", "too_far", "rescued",
					"pat", "pat_hungry", "forgive", "renamed", "outfit", "outfit_off", "personality", "busy", "wake" -> Priority.REPLY;
			default -> Priority.AUTO;
		};
	}
}
