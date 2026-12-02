package ru.pechenkanow.emeraldbuddy;

import com.google.gson.JsonParser;
import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/** Vosk — быстрое офлайн-распознавание (менее точное, чем Whisper). Запасной вариант. */
final class VoskEngine {
	private static final String MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip";
	private static final String MODEL_DIR = "vosk-model-small-ru-0.22";

	private final Model model;

	private VoskEngine(Model model) {
		this.model = model;
	}

	static VoskEngine load(Consumer<String> progress) throws Exception {
		Path dir = PetConfig.dataDir();
		Path modelDir = dir.resolve(MODEL_DIR);
		if (!Files.isDirectory(modelDir)) {
			Path zip = dir.resolve("vosk-model.zip");
			Downloader.download(MODEL_URL, zip, "Скачиваю модель Vosk", progress);
			progress.accept("Распаковываю...");
			Downloader.unzip(zip, dir);
			Files.deleteIfExists(zip);
		}
		progress.accept("Загружаю модель речи...");
		LibVosk.setLogLevel(LogLevel.WARNINGS);
		return new VoskEngine(new Model(findModelRoot(modelDir).toAbsolutePath().toString()));
	}

	String transcribe(short[] pcm16k) throws Exception {
		byte[] bytes = new byte[pcm16k.length * 2];
		for (int i = 0; i < pcm16k.length; i++) {
			bytes[2 * i] = (byte) pcm16k[i];
			bytes[2 * i + 1] = (byte) (pcm16k[i] >> 8);
		}
		StringBuilder full = new StringBuilder();
		try (Recognizer rec = new Recognizer(model, AudioCapture.RATE)) {
			int chunk = 8000;
			for (int off = 0; off < bytes.length; off += chunk) {
				int len = Math.min(chunk, bytes.length - off);
				byte[] part = new byte[len];
				System.arraycopy(bytes, off, part, 0, len);
				if (rec.acceptWaveForm(part, len)) append(full, field(result(rec, "vosk_recognizer_result"), "text"));
			}
			append(full, field(result(rec, "vosk_recognizer_final_result"), "text"));
		}
		return full.toString().strip();
	}

	private static Path findModelRoot(Path dir) throws Exception {
		if (Files.isDirectory(dir.resolve("am")) || Files.isDirectory(dir.resolve("conf"))) return dir;
		try (var s = Files.list(dir)) {
			for (Path p : s.toList()) {
				if (Files.isDirectory(p.resolve("am")) || Files.isDirectory(p.resolve("conf"))) return p;
			}
		}
		throw new RuntimeException("Не нашёл модель Vosk в " + dir);
	}

	// Vosk отдаёт UTF-8, а JNA на Windows читает в cp1251 — забираем сырой указатель сами.
	private static NativeLibrary lib;
	private static boolean rawFailed;

	private static String result(Recognizer rec, String fn) {
		if (!rawFailed) {
			try {
				if (lib == null) lib = NativeLibrary.getInstance(Platform.isWindows() ? "libvosk" : "vosk");
				Function f = lib.getFunction(fn);
				Pointer p = (Pointer) f.invoke(Pointer.class, new Object[]{rec.getPointer()});
				return p == null ? "" : p.getString(0, "UTF-8");
			} catch (Throwable t) {
				rawFailed = true;
			}
		}
		String s = fn.equals("vosk_recognizer_final_result") ? rec.getFinalResult() : rec.getResult();
		if (s == null) return "";
		Charset sys = Charset.forName(System.getProperty("native.encoding", Charset.defaultCharset().name()));
		return sys.equals(StandardCharsets.UTF_8) ? s : new String(s.getBytes(sys), StandardCharsets.UTF_8);
	}

	private static void append(StringBuilder sb, String s) {
		if (s != null && !s.isBlank()) sb.append(' ').append(s);
	}

	private static String field(String json, String key) {
		try {
			var o = JsonParser.parseString(json).getAsJsonObject();
			return o.has(key) ? o.get(key).getAsString() : "";
		} catch (Exception e) {
			return "";
		}
	}
}
