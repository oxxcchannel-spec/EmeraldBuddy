package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import java.util.Locale;

/**
 * Голосовой ввод.
 * Режимы: push — держи клавишу; toggle — нажал, говоришь, нажал; wake — слушает всегда и реагирует, когда звучит имя питомца.
 * Движки: Whisper (точный, по умолчанию) или Vosk (быстрый).
 */
public final class SpeechInput {
	public enum State { OFF, PREPARING, READY, LISTENING, PROCESSING, TESTING, ERROR }

	private static volatile State state = State.OFF;
	private static volatile String status = "";
	private static volatile float level;
	private static volatile boolean recording;
	private static volatile boolean keyHeld;
	private static volatile Object engine; // WhisperEngine или VoskEngine
	private static volatile String engineName = "";
	private static Thread micThread;
	private static boolean autoPrepared;
	private static volatile boolean forced;

	private SpeechInput() {}

	public static State state() { return state; }
	public static String status() { return status; }
	public static float level() { return level; }

	/** Каждый тик: состояние клавиши разговора. */
	public static void update(boolean down) {
		PetConfig cfg = PetConfig.get();
		if (!cfg.voiceEnabled) {
			keyHeld = down;
			return;
		}
		boolean pressed = down && !keyHeld;
		boolean released = !down && keyHeld;
		keyHeld = down;
		if (cfg.micMode.equals("wake")) {
			// Уши готовятся сами при входе в мир — не нужно ничего нажимать.
			if (state == State.OFF && !autoPrepared) {
				autoPrepared = true;
				prepare();
			}
			if (state == State.ERROR && pressed) prepare();
			if (state == State.READY && (micThread == null || !micThread.isAlive())) startWakeLoop();
			// V в этом режиме тоже работает: пока держишь — фраза идёт без имени.
			return;
		}
		if (pressed) {
			switch (state) {
				case OFF, ERROR -> prepare();
				case READY -> startRecording();
				case LISTENING -> {
					if (cfg.micMode.equals("toggle")) recording = false;
				}
				case PREPARING -> Talker.sayQuiet("Подожди, я ещё настраиваю уши... " + status);
				default -> {}
			}
		}
		if (released && state == State.LISTENING && cfg.micMode.equals("push")) recording = false;
	}

	/** Загрузить движок распознавания (и скачать, если нужно). */
	public static void prepare() {
		if (state == State.PREPARING) return;
		state = State.PREPARING;
		status = "готовлюсь...";
		Thread t = new Thread(() -> {
			PetConfig cfg = PetConfig.get();
			try {
				if (cfg.sttEngine.equals("vosk") || !Downloader.isWindows()) {
					engine = VoskEngine.load(s -> status = s);
					engineName = "vosk";
				} else {
					engine = WhisperEngine.load(s -> status = s);
					engineName = "whisper";
				}
				status = "";
				state = State.READY;
				String hint = cfg.micMode.equals("wake") ? "Я слушаю! Просто позови меня по имени." : "Уши готовы! Говори.";
				Minecraft.getInstance().execute(() -> Talker.sayQuiet(hint));
			} catch (Throwable e) {
				// Whisper не встал — пробуем Vosk.
				if (!"vosk".equals(cfg.sttEngine)) {
					try {
						EmeraldBuddyClient.LOG.warn("Whisper не запустился, пробую Vosk: {}", e.toString());
						engine = VoskEngine.load(s -> status = s);
						engineName = "vosk";
						status = "";
						state = State.READY;
						Minecraft.getInstance().execute(() -> Talker.sayQuiet("Точные уши не заработали, включил простые."));
						return;
					} catch (Throwable e2) {
						e = e2;
					}
				}
				state = State.ERROR;
				status = e.getMessage() == null ? e.toString() : e.getMessage();
				EmeraldBuddyClient.LOG.error("Голосовой ввод не запустился", e);
				String msg = status;
				Minecraft.getInstance().execute(() -> Talker.sayQuiet("Уши не работают: " + msg));
			}
		}, "EmeraldBuddy-SpeechLoader");
		t.setDaemon(true);
		t.start();
	}

	/** Сбросить (после смены движка/модели/микрофона). */
	public static void reset() {
		recording = false;
		autoPrepared = false;
		engine = null;
		state = State.OFF;
		status = "";
	}

	// ------------------------------------------------------------------ push / toggle

	private static void startRecording() {
		if (micThread != null && micThread.isAlive()) return;
		recording = true;
		state = State.LISTENING;
		micThread = new Thread(() -> {
			ShortBuffer buf = new ShortBuffer();
			try (AudioCapture mic = AudioCapture.open()) {
				long started = System.currentTimeMillis();
				while (recording && System.currentTimeMillis() - started < 20000) {
					buf.add(mic.read());
					level = mic.level();
				}
				// хвост 0.25 с после отпускания — чтобы не обрезать последнее слово
				long tail = System.currentTimeMillis();
				while (System.currentTimeMillis() - tail < 250) buf.add(mic.read());
			} catch (Throwable e) {
				fail("Микрофон: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
				return;
			}
			level = 0;
			process(buf.toArray(), false);
		}, "EmeraldBuddy-Mic");
		micThread.setDaemon(true);
		micThread.start();
	}

	// ------------------------------------------------------------------ wake word

	private static void startWakeLoop() {
		micThread = new Thread(() -> {
			try (AudioCapture mic = AudioCapture.open()) {
				ShortBuffer pre = new ShortBuffer();
				ShortBuffer phrase = null;
				int silentChunks = 0;
				while (PetConfig.get().micMode.equals("wake") && state != State.OFF && state != State.ERROR) {
					short[] chunk = mic.read();
					level = mic.level();
					float thr = Math.max(0.003f, PetConfig.get().micThreshold);
					boolean loud = level > thr && !Tts.speaking(); // свой же голос не слушаем
					boolean held = keyHeld;
					if (phrase == null) {
						pre.add(chunk);
						pre.keepLast(AudioCapture.RATE * 4 / 10); // 0.4 с до начала фразы
						if ((loud || held) && state == State.READY) {
							phrase = new ShortBuffer();
							phrase.add(pre.toArray());
							silentChunks = 0;
							forced = held;
							if (held) state = State.LISTENING;
						}
					} else {
						phrase.add(chunk);
						if (held) forced = true;
						silentChunks = (loud || held) ? 0 : silentChunks + 1;
						boolean end = forced ? !held : silentChunks > 40; // по клавише — до отпускания, иначе 0.8 с тишины
						if (end || phrase.size() > AudioCapture.RATE * 15) {
							short[] audio = phrase.toArray();
							phrase = null;
							pre = new ShortBuffer();
							boolean needName = !forced && !Talker.inConversation(); // в разговоре имя повторять не надо
							forced = false;
							if (state == State.LISTENING) state = State.READY;
							if (audio.length > AudioCapture.RATE / 2) process(audio, needName);
						}
					}
				}
			} catch (Throwable e) {
				fail("Микрофон: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
			}
			level = 0;
		}, "EmeraldBuddy-WakeMic");
		micThread.setDaemon(true);
		micThread.start();
	}

	// ------------------------------------------------------------------ распознавание

	private static void process(short[] audio, boolean needWakeWord) {
		if (AudioCapture.rms(audio) < 0.004f) {
			state = State.READY;
			if (!needWakeWord) Minecraft.getInstance().execute(() -> Talker.sayQuiet("Я ничего не услышал... Проверь микрофон: /gem mic test"));
			return;
		}
		state = State.PROCESSING;
		String text;
		try {
			text = recognize(AudioCapture.normalize(audio));
		} catch (Throwable e) {
			fail("Распознавание: " + e.getMessage());
			return;
		}
		state = State.READY;
		String t = text == null ? "" : text.strip();
		if (needWakeWord) {
			String stripped = WakeWord.match(t);
			if (stripped == null) return; // имя не прозвучало — это было не ему
			t = stripped;
			if (t.isEmpty()) {
				Minecraft.getInstance().execute(() -> {
					Emotion.set(Emotion.Kind.SURPRISED, 40);
					Talker.say("Да? Я слушаю!");
				});
				return;
			}
		}
		String finalText = t;
		Minecraft.getInstance().execute(() -> {
			if (finalText.isEmpty()) {
				Talker.sayQuiet("Не расслышал... Скажи ещё раз?");
			} else {
				EmeraldBuddyClient.showQuestion(finalText);
				Brain.ask(finalText);
			}
		});
	}

	static String recognize(short[] audio) throws Exception {
		Object e = engine;
		if (e instanceof WhisperEngine w) return w.transcribe(audio);
		if (e instanceof VoskEngine v) return v.transcribe(audio);
		throw new IllegalStateException("движок не загружен");
	}

	static boolean ready() {
		return engine != null && state != State.PREPARING;
	}

	/** Убирает имя питомца из начала фразы. null — имени нет. */
	private static String stripWakeWord(String text) {
		String name = PetConfig.get().name.toLowerCase(Locale.ROOT).replace('ё', 'е');
		String low = text.toLowerCase(Locale.ROOT).replace('ё', 'е');
		String[] variants = {name, name.length() > 3 ? name.substring(0, name.length() - 1) : name, "эй " + name};
		for (String v : variants) {
			int i = low.indexOf(v);
			if (i >= 0 && i < 12) {
				int end = i + v.length();
				while (end < text.length() && !Character.isWhitespace(text.charAt(end))) end++;
				return text.substring(end).replaceFirst("^[\\s,.!?—-]+", "").strip();
			}
		}
		return null;
	}

	private static void fail(String msg) {
		state = engine != null ? State.READY : State.ERROR;
		level = 0;
		EmeraldBuddyClient.LOG.warn(msg);
		Minecraft.getInstance().execute(() -> Talker.sayQuiet(msg));
	}

	// ------------------------------------------------------------------ тест микрофона

	/** 4 секунды записи с индикатором громкости, затем проигрывает запись и показывает, что распознано. */
	public static void test() {
		if (state == State.LISTENING || state == State.TESTING || state == State.PROCESSING) return;
		State before = state;
		state = State.TESTING;
		Thread t = new Thread(() -> {
			ShortBuffer buf = new ShortBuffer();
			float peak = 0;
			try (AudioCapture mic = AudioCapture.open()) {
				long start = System.currentTimeMillis();
				while (System.currentTimeMillis() - start < 4000) {
					buf.add(mic.read());
					level = mic.level();
					peak = Math.max(peak, level);
				}
			} catch (Throwable e) {
				state = before;
				fail("Тест микрофона: " + e.getMessage());
				return;
			}
			level = 0;
			short[] audio = buf.toArray();
			float avg = AudioCapture.rms(audio);
			String verdict = peak < 0.01f ? "Очень тихо! Подними усиление (/gem mic gain 300) или выбери другой микрофон."
					: peak > 0.95f ? "Слишком громко, звук хрипит. Убавь усиление (/gem mic gain 80)."
					: "Громкость нормальная.";
			String levels = String.format(Locale.ROOT, " (пик %.0f%%, средняя %.1f%%)", peak * 100, avg * 100);
			try {
				playBack(audio);
			} catch (Exception ignored) {}
			String heard = "";
			if (engine != null) {
				try {
					heard = recognize(AudioCapture.normalize(audio));
				} catch (Exception ignored) {}
			}
			state = engine != null ? State.READY : before;
			String h = heard;
			Minecraft.getInstance().execute(() -> Talker.sayQuiet(verdict + levels
					+ (engine == null ? "" : h.isBlank() ? " Слов не разобрал." : " Я услышал: «" + h + "»")));
		}, "EmeraldBuddy-MicTest");
		t.setDaemon(true);
		t.start();
		Talker.sayQuiet("Тест микрофона: скажи что-нибудь в течение 4 секунд...");
	}

	private static void playBack(short[] audio) throws Exception {
		byte[] bytes = new byte[audio.length * 2];
		for (int i = 0; i < audio.length; i++) {
			bytes[2 * i] = (byte) audio[i];
			bytes[2 * i + 1] = (byte) (audio[i] >> 8);
		}
		Clip clip = AudioSystem.getClip();
		clip.open(new AudioFormat(AudioCapture.RATE, 16, 1, true, false), bytes, 0, bytes.length);
		clip.start();
		Thread.sleep(audio.length * 1000L / AudioCapture.RATE + 200);
		clip.close();
	}

	/** Простой растущий буфер short[]. */
	static final class ShortBuffer {
		private short[] data = new short[AudioCapture.RATE * 2];
		private int size;

		void add(short[] s) {
			if (size + s.length > data.length) data = java.util.Arrays.copyOf(data, Math.max(data.length * 2, size + s.length));
			System.arraycopy(s, 0, data, size, s.length);
			size += s.length;
		}

		void keepLast(int n) {
			if (size <= n) return;
			System.arraycopy(data, size - n, data, 0, n);
			size = n;
		}

		int size() {
			return size;
		}

		short[] toArray() {
			return java.util.Arrays.copyOf(data, size);
		}
	}
}
