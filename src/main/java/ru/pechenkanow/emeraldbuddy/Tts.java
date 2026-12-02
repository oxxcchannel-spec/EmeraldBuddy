package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineEvent;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Голос питомца.
 * <ul>
 *   <li><b>piper</b> — нейросетевой офлайн-синтез (живой голос). Скачивается один раз (~85 МБ).</li>
 *   <li><b>windows</b> — системный голос Windows (если Piper не нужен).</li>
 * </ul>
 * Голос слегка повышается (питомец маленький), без металлических эффектов.
 */
public final class Tts {
	private static final String PIPER_ZIP = "https://github.com/rhasspy/piper/releases/download/2023.11.14-2/piper_windows_amd64.zip";
	private static final String VOICES = "https://huggingface.co/rhasspy/piper-voices/resolve/main/ru/ru_RU/";

	private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "EmeraldBuddy-TTS");
		t.setDaemon(true);
		return t;
	});
	private static final AtomicInteger GENERATION = new AtomicInteger();

	private static volatile boolean broken;
	private static volatile boolean speaking;
	private static volatile String status = "";
	private static volatile String lastError = "";

	private static Process piper;
	private static String piperVoice;
	private static BufferedWriter piperIn;
	private static BufferedReader piperOut;

	private static Process ps;
	private static BufferedWriter psIn;
	private static BufferedReader psOut;

	private static Clip current;

	private Tts() {}

	public static boolean enabled() {
		PetConfig c = PetConfig.get();
		return c.tts && !"off".equals(c.ttsEngine) && !broken;
	}

	public static boolean speaking() {
		return speaking;
	}

	public static String status() {
		PetConfig c = PetConfig.get();
		if (!c.tts || "off".equals(c.ttsEngine)) return "выключен";
		if (broken) return "не работает: " + lastError;
		if (!status.isEmpty()) return status;
		return "включён (" + c.ttsEngine + (c.ttsEngine.equals("piper") ? ", голос " + c.ttsVoice : "") + ")";
	}

	public static void reset() {
		broken = false;
		lastError = "";
		status = "";
		stopProcesses();
	}

	public static void stop() {
		GENERATION.incrementAndGet();
		Clip c = current;
		if (c != null) c.stop();
	}

	/** Сказать вслух. Новая фраза прерывает старую. */
	public static void speak(String text) {
		if (!enabled() || text == null || text.isBlank()) return;
		String clean = text.replaceAll("[*_#<>«»\"\\[\\]()]", "").replace("...", ",").replaceAll("\\s+", " ").strip();
		if (clean.isEmpty()) return;
		int gen = GENERATION.incrementAndGet();
		EXEC.submit(() -> {
			if (gen != GENERATION.get()) return; // уже есть новая фраза
			try {
				Path wav = synthesize(clean);
				if (gen != GENERATION.get()) return;
				play(wav);
			} catch (Throwable e) {
				broken = true;
				speaking = false;
				status = "";
				lastError = e.getMessage() == null ? e.toString() : e.getMessage();
				EmeraldBuddyClient.LOG.warn("Синтез речи не работает: {}", lastError);
				Minecraft.getInstance().execute(() -> Talker.sayQuiet("Голос не заработал: " + lastError + ". Пока говорю звуками."));
			}
		});
	}

	// ------------------------------------------------------------------ синтез

	private static Path synthesize(String text) throws Exception {
		PetConfig c = PetConfig.get();
		Path dir = PetConfig.dataDir().resolve("tts");
		Files.createDirectories(dir);
		if ("windows".equals(c.ttsEngine) || !Downloader.isWindows()) {
			return systemVoice(text, dir);
		}
		return piper(text, dir);
	}

	/** Заранее скачать голос в фоне (при входе в мир), чтобы первая фраза не ждала. */
	public static void prepareAsync() {
		PetConfig c = PetConfig.get();
		if (!c.tts || !"piper".equals(c.ttsEngine) || !Downloader.isWindows() || broken) return;
		EXEC.submit(() -> {
			try {
				ensurePiper();
			} catch (Throwable e) {
				broken = true;
				status = "";
				lastError = e.getMessage() == null ? e.toString() : e.getMessage();
				EmeraldBuddyClient.LOG.warn("Не удалось подготовить Piper: {}", lastError);
			}
		});
	}

	/** Текст статуса загрузки для HUD (пусто — ничего не качается). */
	public static String downloadStatus() {
		return status;
	}

	/** Ставит Piper и голос, если их ещё нет. */
	public static void ensurePiper() throws Exception {
		PetConfig c = PetConfig.get();
		Path root = PetConfig.dataDir().resolve("piper");
		if (Downloader.find(root, "piper.exe") == null) {
			Path zip = root.resolve("piper.zip");
			Downloader.download(PIPER_ZIP, zip, "Скачиваю голосовой движок", s -> status = s);
			status = "Распаковываю голосовой движок...";
			Downloader.unzip(zip, root);
			Files.deleteIfExists(zip);
		}
		String v = voiceFile(c.ttsVoice);
		Path onnx = root.resolve("voices").resolve(v + ".onnx");
		if (!Files.exists(onnx)) {
			String base = VOICES + c.ttsVoice + "/medium/" + v;
			Downloader.download(base + ".onnx.json", root.resolve("voices").resolve(v + ".onnx.json"), "Скачиваю голос", s -> status = s);
			Downloader.download(base + ".onnx", onnx, "Скачиваю голос (" + c.ttsVoice + ")", s -> status = s);
		}
		status = "";
	}

	private static String voiceFile(String voice) {
		String v = switch (voice) {
			case "dmitri", "denis", "ruslan" -> voice;
			default -> "irina";
		};
		return "ru_RU-" + v + "-medium";
	}

	/** Один постоянный процесс Piper: модель загружается один раз, дальше фразы синтезируются быстро. */
	private static Path piper(String text, Path outDir) throws Exception {
		PetConfig c = PetConfig.get();
		ensurePiper();
		Path root = PetConfig.dataDir().resolve("piper");
		Path exe = Downloader.find(root, "piper.exe");
		String voiceKey = c.ttsVoice + "@" + c.ttsSpeed;
		if (piper == null || !piper.isAlive() || !voiceKey.equals(piperVoice)) {
			stopProcesses();
			Path model = root.resolve("voices").resolve(voiceFile(c.ttsVoice) + ".onnx");
			float lengthScale = 1f / Math.max(0.5f, Math.min(2f, c.ttsSpeed));
			// Относительные пути — Piper на Windows не любит русские буквы в путях.
			Path work = exe.getParent();
			Files.createDirectories(work.resolve("out"));
			ProcessBuilder pb = new ProcessBuilder(exe.toString(), "--model", work.relativize(model).toString(),
					"--output_dir", "out", "--length_scale", String.format(Locale.ROOT, "%.2f", lengthScale),
					"--sentence_silence", "0.15");
			pb.directory(exe.getParent().toFile());
			pb.redirectError(ProcessBuilder.Redirect.DISCARD);
			piper = pb.start();
			piperVoice = voiceKey;
			piperIn = new BufferedWriter(new OutputStreamWriter(piper.getOutputStream(), StandardCharsets.UTF_8));
			piperOut = new BufferedReader(new InputStreamReader(piper.getInputStream(), StandardCharsets.UTF_8));
		}
		piperIn.write(text.replace('\n', ' '));
		piperIn.newLine();
		piperIn.flush();
		String line;
		long until = System.currentTimeMillis() + 20000;
		while ((line = piperOut.readLine()) != null) {
			String l = line.strip();
			if (l.toLowerCase(Locale.ROOT).endsWith(".wav")) {
				Path wav = Path.of(l);
				if (!wav.isAbsolute()) wav = exe.getParent().resolve(l);
				return wav;
			}
			if (System.currentTimeMillis() > until) break;
		}
		throw new RuntimeException("Piper не ответил");
	}

	private static Path systemVoice(String text, Path dir) throws Exception {
		Path txt = dir.resolve("say.txt");
		Path wav = dir.resolve("say-" + System.nanoTime() + ".wav");
		Files.writeString(txt, text, StandardCharsets.UTF_8);
		String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		if (os.contains("win")) {
			if (ps == null || !ps.isAlive()) {
				String script = String.join("; ",
						"Add-Type -AssemblyName System.Speech",
						"$s = New-Object System.Speech.Synthesis.SpeechSynthesizer",
						"$v = $s.GetInstalledVoices() | Where-Object { $_.VoiceInfo.Culture.Name -eq 'ru-RU' } | Select-Object -First 1",
						"if ($v) { $s.SelectVoice($v.VoiceInfo.Name) } else { [Console]::Out.WriteLine('NOVOICE'); [Console]::Out.Flush(); exit }",
						"[Console]::Out.WriteLine('READY'); [Console]::Out.Flush()",
						"while ($true) { $line = [Console]::In.ReadLine(); if ($line -eq $null) { break }; "
								+ "$p = $line.Split('|'); $t = [IO.File]::ReadAllText($p[0], [Text.Encoding]::UTF8); "
								+ "$s.SetOutputToWaveFile($p[1]); $s.Speak($t); $s.SetOutputToNull(); "
								+ "[Console]::Out.WriteLine('DONE'); [Console]::Out.Flush() }");
				ps = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", script)
						.redirectErrorStream(true).start();
				psIn = new BufferedWriter(new OutputStreamWriter(ps.getOutputStream(), StandardCharsets.UTF_8));
				psOut = new BufferedReader(new InputStreamReader(ps.getInputStream(), StandardCharsets.UTF_8));
				waitFor(psOut, "READY");
			}
			psIn.write(txt.toAbsolutePath() + "|" + wav.toAbsolutePath());
			psIn.newLine();
			psIn.flush();
			waitFor(psOut, "DONE");
		} else if (os.contains("mac")) {
			run("say", "-v", "Milena", "-f", txt.toString(), "-o", wav.toString(), "--data-format=LEI16@22050");
		} else {
			run("espeak-ng", "-v", "ru", "-f", txt.toString(), "-w", wav.toString());
		}
		return wav;
	}

	private static void waitFor(BufferedReader out, String word) throws Exception {
		String line;
		while ((line = out.readLine()) != null) {
			if (line.strip().equals(word)) return;
			if (line.strip().equals("NOVOICE")) {
				throw new RuntimeException("в Windows нет русского голоса — включи Piper: /gem tts engine piper");
			}
		}
		throw new RuntimeException("системный синтез не ответил");
	}

	private static void run(String... cmd) throws Exception {
		Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
		if (p.waitFor() != 0) throw new RuntimeException(cmd[0] + " завершился с ошибкой");
	}

	private static void stopProcesses() {
		if (piper != null) piper.destroy();
		if (ps != null) ps.destroy();
		piper = null;
		ps = null;
	}

	// ------------------------------------------------------------------ воспроизведение

	private static void play(Path wav) throws Exception {
		PetConfig c = PetConfig.get();
		byte[] pcm;
		AudioFormat fmt;
		try (AudioInputStream in = AudioSystem.getAudioInputStream(wav.toFile())) {
			AudioFormat src = in.getFormat();
			AudioFormat target = new AudioFormat(src.getSampleRate(), 16, 1, true, false);
			try (AudioInputStream conv = AudioSystem.getAudioInputStream(target, in)) {
				pcm = conv.readAllBytes();
			}
			// Чуть выше голос: проигрываем с повышенной частотой (как у маленького существа).
			float pitch = Math.max(0.8f, Math.min(1.4f, c.ttsPitch));
			fmt = new AudioFormat(target.getSampleRate() * pitch, 16, 1, true, false);
		}
		try {
			Files.deleteIfExists(wav);
		} catch (Exception ignored) {}
		fadeEdges(pcm);

		if (c.ttsChime) {
			Minecraft mc = Minecraft.getInstance();
			EmeraldPet pet = EmeraldBuddyClient.pet();
			if (pet != null) mc.execute(() -> {
				if (mc.level != null) Sfx.play(mc.level, pet.soundPos(), Sfx.CHIME, 0.25f, 1.7f);
			});
		}

		Clip clip = AudioSystem.getClip();
		clip.open(fmt, pcm, 0, pcm.length);
		try {
			FloatControl vol = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
			float v = Math.max(0.01f, Math.min(1f, c.ttsVolume));
			vol.setValue(Math.max(vol.getMinimum(), (float) (20 * Math.log10(v))));
		} catch (Exception ignored) {}
		Clip old = current;
		if (old != null) old.close();
		current = clip;
		speaking = true;
		clip.addLineListener(e -> {
			if (e.getType() == LineEvent.Type.STOP) speaking = false;
		});
		clip.start();
	}

	/** Плавное начало/конец, чтобы не было щелчков. */
	private static void fadeEdges(byte[] pcm) {
		int n = pcm.length / 2, fade = Math.min(n / 4, 400);
		for (int i = 0; i < fade; i++) {
			float k = i / (float) fade;
			scale(pcm, i, k);
			scale(pcm, n - 1 - i, k);
		}
	}

	private static void scale(byte[] pcm, int i, float k) {
		short s = (short) ((pcm[2 * i] & 0xFF) | (pcm[2 * i + 1] << 8));
		s = (short) (s * k);
		pcm[2 * i] = (byte) s;
		pcm[2 * i + 1] = (byte) (s >> 8);
	}
}
