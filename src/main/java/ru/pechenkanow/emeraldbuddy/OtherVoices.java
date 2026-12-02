package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Голоса других игроков из Simple Voice Chat.
 * Питомец поворачивается к говорящему, а если включено распознавание — понимает, что сказали,
 * и реагирует, когда зовут его по имени или говорят про алмазы, криперов и т.п.
 * Всё распознаётся только на этом компьютере и никуда не отправляется.
 */
public final class OtherVoices {
	private static final class Utterance {
		final SpeechInput.ShortBuffer audio = new SpeechInput.ShortBuffer();
		volatile long last = System.currentTimeMillis();
	}

	private static final Map<UUID, Utterance> ACTIVE = new ConcurrentHashMap<>();
	private static final Map<UUID, Long> NOTICED = new ConcurrentHashMap<>();
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "EmeraldBuddy-OtherVoices");
		t.setDaemon(true);
		return t;
	});
	private static final AtomicInteger QUEUED = new AtomicInteger();

	private OtherVoices() {}

	/** Вызывается из Simple Voice Chat (не из игрового потока!). Звук: 48 кГц моно. */
	public static void feed(UUID speaker, short[] pcm48k) {
		if (!PetConfig.get().hearOthers || pcm48k == null || pcm48k.length == 0) return;
		Utterance u = ACTIVE.computeIfAbsent(speaker, k -> new Utterance());
		short[] down = new short[pcm48k.length / 3];
		for (int i = 0; i < down.length; i++) {
			down[i] = (short) ((pcm48k[3 * i] + pcm48k[3 * i + 1] + pcm48k[3 * i + 2]) / 3);
		}
		synchronized (u) {
			if (u.audio.size() < AudioCapture.RATE * 15) u.audio.add(down);
		}
		u.last = System.currentTimeMillis();
	}

	public static void tick(Minecraft mc) {
		if (ACTIVE.isEmpty() || mc.level == null || mc.player == null) return;
		long now = System.currentTimeMillis();
		EmeraldPet pet = EmeraldBuddyClient.pet();
		Iterator<Map.Entry<UUID, Utterance>> it = ACTIVE.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<UUID, Utterance> e = it.next();
			Player speaker = mc.level.getPlayerByUUID(e.getKey());
			Utterance u = e.getValue();
			// Пока говорит — питомец смотрит на него.
			if (speaker != null && pet != null && now - u.last < 300) pet.lookAt(speaker.getEyePosition(), 20);
			if (now - u.last < 700) continue; // фраза ещё не закончилась
			it.remove();
			if (speaker == null || speaker == mc.player) continue;
			String name = speaker.getName().getString();
			short[] audio;
			synchronized (u) {
				audio = u.audio.toArray();
			}
			// Первый раз за 10 минут — просто замечает.
			if (now - NOTICED.getOrDefault(e.getKey(), 0L) > 600_000) {
				NOTICED.put(e.getKey(), now);
				Brain.setExtra(name);
				PetEvents.trigger("hear_player", 1200);
				Brain.setExtra("");
			}
			if (audio.length < AudioCapture.RATE * 6 / 10 || !SpeechInput.ready() || QUEUED.get() > 1) continue;
			QUEUED.incrementAndGet();
			WORKER.submit(() -> {
				try {
					String text = SpeechInput.recognize(AudioCapture.normalize(audio));
					if (text != null && !text.isBlank()) mc.execute(() -> react(name, text));
				} catch (Exception ex) {
					EmeraldBuddyClient.LOG.debug("Не распознал речь игрока: {}", ex.toString());
				} finally {
					QUEUED.decrementAndGet();
				}
			});
		}
	}

	private static final java.util.regex.Pattern CHAT = java.util.regex.Pattern.compile("^(?:\\[[^\\]]*\\]\\s*)*<?([A-Za-z0-9_]{2,16})>?\\s*[:»>]?\\s+(.+)$");

	/**
	 * Сообщение в чате от игрока рядом, который обращается к питомцу: «Изи, привет».
	 * Работает и без Simple Voice Chat.
	 */
	public static void onChat(net.minecraft.network.chat.Component message) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || !PetConfig.get().hearOthers) return;
		java.util.regex.Matcher m = CHAT.matcher(message.getString().strip());
		if (!m.find()) return;
		String who = m.group(1), text = m.group(2);
		if (who.equals(mc.player.getName().getString())) return;
		// Только игроки рядом (в пределах 32 блоков) — питомец же их «слышит».
		Player speaker = null;
		for (Player pl : mc.level.players()) if (pl.getName().getString().equals(who)) speaker = pl;
		if (speaker == null || speaker.distanceTo(mc.player) > 32) return;
		String rest = WakeWord.match(text);
		if (rest == null) return;
		EmeraldPet pet = EmeraldBuddyClient.pet();
		if (pet != null) pet.lookAt(speaker.getEyePosition(), 60);
		Player sp = speaker;
		mc.execute(() -> Brain.askFrom(sp.getName().getString(), rest));
	}

	private static void react(String player, String text) {
		String low = text.toLowerCase(Locale.ROOT).replace('ё', 'е');
		String rest = WakeWord.match(text);
		if (rest != null) {
			// Другой игрок обратился к питомцу по имени — отвечает ему.
			Emotion.set(Emotion.Kind.SURPRISED, 60);
			Brain.askFrom(player, rest);
			return;
		}
		String topic = low.contains("алмаз") ? "про алмазы" : low.contains("крипер") ? "про криперов"
				: low.contains("помоги") || low.contains("спасите") ? "просит помощи" : low.contains("привет") ? "здоровается" : null;
		if (topic != null) {
			Brain.setExtra(player + "|" + topic);
			PetEvents.trigger("heard_topic", 400);
			Brain.setExtra("");
		}
	}
}
