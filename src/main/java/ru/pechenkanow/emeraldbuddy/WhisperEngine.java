package ru.pechenkanow.emeraldbuddy;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Распознавание речи через whisper.cpp — гораздо точнее Vosk, особенно для русского.
 * Программа (~4 МБ) и модель (base ~60 МБ, small ~190 МБ, turbo ~570 МБ) скачиваются один раз.
 */
final class WhisperEngine {
	private static final String MODELS = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/";

	/** Типичные «галлюцинации» Whisper на тишине. */
	private static final List<String> HALLUCINATIONS = List.of("субтитр", "продолжение следует", "спасибо за просмотр",
			"редактор", "корректор", "подписывайтесь", "dimatorzok", "amara.org", "blank_audio", "музыка");

	private final Path exe;
	private final Path model;

	private WhisperEngine(Path exe, Path model) {
		this.exe = exe;
		this.model = model;
	}

	static String modelFile(String name) {
		return switch (name) {
			case "base" -> "ggml-base-q5_1.bin";
			case "turbo" -> "ggml-large-v3-turbo-q5_0.bin";
			default -> "ggml-small-q5_1.bin";
		};
	}

	static WhisperEngine load(Consumer<String> progress) throws Exception {
		if (!Downloader.isWindows()) throw new RuntimeException("Whisper ставится автоматически только на Windows");
		Path root = PetConfig.dataDir().resolve("whisper");
		Path exe = Downloader.find(root, "whisper-cli.exe");
		if (exe == null) {
			progress.accept("Ищу программу распознавания...");
			String url = Downloader.githubAsset("ggml-org/whisper.cpp", "whisper-bin-x64.zip");
			Path zip = root.resolve("whisper.zip");
			Downloader.download(url, zip, "Скачиваю распознавание", progress);
			progress.accept("Распаковываю...");
			Downloader.unzip(zip, root.resolve("bin"));
			Files.deleteIfExists(zip);
			exe = Downloader.find(root, "whisper-cli.exe");
			if (exe == null) throw new RuntimeException("в архиве нет whisper-cli.exe");
		}
		String file = modelFile(PetConfig.get().whisperModel);
		Path model = root.resolve(file);
		if (!Files.exists(model)) {
			Downloader.download(MODELS + file, model, "Скачиваю модель речи", progress);
		}
		return new WhisperEngine(exe, model);
	}

	String transcribe(short[] pcm16k) throws Exception {
		// Пути передаём относительными (только латиница): whisper.cpp на Windows плохо понимает
		// русские буквы в путях (например, C:\Users\Алиш\...).
		Path work = exe.getParent();
		String wavName = "input-" + System.nanoTime() + ".wav";
		Path wav = work.resolve(wavName);
		writeWav(pcm16k, wav);
		try {
			int threads = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() - 1));
			String modelArg = work.relativize(model).toString();
			ProcessBuilder pb = new ProcessBuilder(exe.toString(), "-m", modelArg, "-f", wavName,
					"-l", "ru", "-nt", "-np", "-t", String.valueOf(threads));
			pb.directory(work.toFile());
			pb.redirectError(ProcessBuilder.Redirect.DISCARD);
			Process p = pb.start();
			byte[] out = p.getInputStream().readAllBytes();
			if (!p.waitFor(60, TimeUnit.SECONDS)) {
				p.destroyForcibly();
				throw new RuntimeException("распознавание слишком долгое");
			}
			return clean(new String(out, StandardCharsets.UTF_8));
		} finally {
			Files.deleteIfExists(wav);
		}
	}

	static String clean(String text) {
		String t = text.replaceAll("\\[[^\\]]*\\]", " ").replaceAll("\\([^)]*\\)", " ").replaceAll("\\s+", " ").strip();
		String low = t.toLowerCase(Locale.ROOT);
		for (String h : HALLUCINATIONS) if (low.contains(h)) return "";
		if (low.replaceAll("[^\\p{L}]", "").length() < 2) return "";
		return t;
	}

	static void writeWav(short[] pcm, Path file) throws Exception {
		Files.createDirectories(file.getParent());
		byte[] bytes = new byte[pcm.length * 2];
		for (int i = 0; i < pcm.length; i++) {
			bytes[2 * i] = (byte) pcm[i];
			bytes[2 * i + 1] = (byte) (pcm[i] >> 8);
		}
		AudioFormat fmt = new AudioFormat(AudioCapture.RATE, 16, 1, true, false);
		try (AudioInputStream ais = new AudioInputStream(new ByteArrayInputStream(bytes), fmt, pcm.length)) {
			AudioSystem.write(ais, AudioFileFormat.Type.WAVE, file.toFile());
		}
	}
}
