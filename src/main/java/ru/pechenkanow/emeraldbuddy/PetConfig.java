package ru.pechenkanow.emeraldbuddy;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Все настройки питомца. Хранятся в config/emeraldbuddy.json. */
public final class PetConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("emeraldbuddy.json");

	/** Версия настроек — для обновления старых конфигов. */
	public int configVersion = 0;

	// --- Питомец ---
	public String name = "Изи";
	/** id характера из {@link Personality}. */
	public String personality = "cheerful";
	/** Свой характер, если personality = custom. */
	public String customPersonality = "";
	/** FOLLOW / STAY / SHOULDER / POCKET — запоминается между заходами. */
	public String mode = "FOLLOW";

	/** Мордочка спереди (true) или на другой стороне (false) — на случай, если модель повёрнута. */
	public boolean faceFront = true;
	/** Ключ активации мода. */
	public String licenseKey = "";

	// --- Аксессуары (id предметов) ---
	public String hat = "";
	public String hold = "";
	public String back = "";
	/** Волшебный блеск, как у зачарованных предметов. */
	public boolean glint = false;
	/** След из частиц: none, sparkle, heart, flame, note, star, snow. */
	public String trail = "none";
	/** Старое поле (версия 1.0) — переносится в hat. */
	public String outfit = "";

	// --- Речь и события ---
	/** Звуки речи: mix (опыт + добыча руды), xp, ore, off. */
	public String talkSounds = "mix";
	/** Дублировать реплики в чат (видно только тебе). */
	public boolean chatLog = true;
	/** Реагировать на события (алмазы, гром, элитры...). */
	public boolean events = true;

	// --- Настроение (меняется само) ---
	public int mood = 70;
	public int hunger = 20;
	/** Счётчики для «ветвящегося характера». */
	public int pats = 0;
	public int drownings = 0;
	/** Разрешить характеру меняться от обращения. */
	public boolean evolvingPersonality = true;

	// --- Запомненные места: "мир|измерение|имя" -> "x y z" ---
	public java.util.Map<String, String> places = new java.util.LinkedHashMap<>();

	// --- Голос питомца (синтез речи) ---
	public boolean tts = true;
	/** piper (нейросеть, лучше всего), windows (системный), off. */
	public String ttsEngine = "piper";
	/** Голос Piper: irina, dmitri, denis, ruslan. */
	public String ttsVoice = "irina";
	/** Высота голоса: 1.0 — как есть, 1.1 — чуть выше (милее). */
	public float ttsPitch = 1.1f;
	/** Скорость речи: 1.0 — нормально. */
	public float ttsSpeed = 1.0f;
	public float ttsVolume = 0.8f;
	/** Тихий «дзинь» перед фразой. */
	public boolean ttsChime = true;

	// --- Микрофон и распознавание ---
	/** whisper (точный), vosk (быстрый, но хуже). */
	public String sttEngine = "whisper";
	/** Модель Whisper: base (быстро), small (точно, по умолчанию), turbo (очень точно, нужен мощный ПК). */
	public String whisperModel = "small";
	/** Имя микрофона (часть названия) или пусто = микрофон по умолчанию. */
	public String micDevice = "";
	/** Усиление микрофона: 1.0 = как есть. */
	public float micGain = 1.5f;
	/** push — держать клавишу, toggle — нажал/нажал, wake — всегда слушает и реагирует на своё имя. */
	public String micMode = "wake";
	/** Порог тишины для режима wake (0..1). */
	public float micThreshold = 0.02f;
	/** Папка для больших файлов (модели речи). Пусто = config/emeraldbuddy. Можно указать, например, D:/emeraldbuddy-data */
	public String dataPath = "";

	// --- Поведение, которое меняется от слов игрока ---
	/** Как питомец называет игрока. */
	public String playerNickname = "";
	/** Болтливость: 0 — молчун, 1 — нормально, 2 — болтун. */
	public int chattiness = 1;
	/** Просьбы игрока о поведении («будь веселее», «не шути про криперов»...). */
	public java.util.List<String> traits = new java.util.ArrayList<>();
	/** Что питомец знает об игроке («любит строить», «любимый моб — лиса»...). */
	public java.util.List<String> facts = new java.util.ArrayList<>();
	/** Сам заводит разговор. */
	public boolean startConversations = true;

	// --- Другие игроки ---
	public boolean watchPlayers = true;
	/** Слышать игроков через Simple Voice Chat (обрабатывается только на твоём ПК). */
	public boolean hearOthers = true;

	// --- Друзья (питомцы других игроков с этим модом, через /msg) ---
	public boolean friends = false;

	// --- ИИ ---
	/** auto — сам ищет ИИ (Ollama, LM Studio, бесплатный онлайн); manual — свой адрес; off — только офлайн-ответы. */
	public String aiMode = "auto";
	/** Разрешить в режиме auto бесплатный онлайн-ИИ (Pollinations), если локального нет. */
	public boolean aiAllowOnline = true;
	public String aiUrl = "http://localhost:11434/v1/chat/completions";
	public String aiModel = "llama3.2";
	public String aiKey = "";
	/** Ключ DeepSeek (platform.deepseek.com). Если задан — в режиме «авто» DeepSeek используется первым. */
	public String deepseekKey = "";
	/** Модель DeepSeek: deepseek-flash (быстрая) или deepseek-v4-pro. */
	public String deepseekModel = "deepseek-flash";

	// --- Голосовой ввод (Vosk, офлайн) ---
	public boolean voiceEnabled = true;
	public String voiceModelUrl = "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip";
	public String voiceModelDir = "vosk-model-small-ru-0.22";

	private static PetConfig instance;

	public static PetConfig get() {
		if (instance == null) load();
		return instance;
	}

	public static void load() {
		try {
			if (Files.exists(FILE)) {
				instance = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), PetConfig.class);
			}
		} catch (Exception e) {
			EmeraldBuddyClient.LOG.warn("Не удалось прочитать конфиг, беру стандартный", e);
		}
		if (instance == null) instance = new PetConfig();
		if (instance.outfit != null && !instance.outfit.isBlank() && instance.hat.isBlank()) {
			instance.hat = instance.outfit;
		}
		instance.outfit = "";
		// Обновление со старых версий: теперь по умолчанию слушает по имени.
		if (instance.configVersion < 3) {
			if ("push".equals(instance.micMode)) instance.micMode = "wake";
			instance.configVersion = 3;
		}
		save();
	}

	public static void save() {
		try {
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, GSON.toJson(instance), StandardCharsets.UTF_8);
		} catch (IOException e) {
			EmeraldBuddyClient.LOG.warn("Не удалось сохранить конфиг", e);
		}
	}

	public static Path dataDir() {
		String custom = instance == null ? "" : instance.dataPath;
		if (custom != null && !custom.isBlank()) return Path.of(custom.strip());
		return FabricLoader.getInstance().getConfigDir().resolve("emeraldbuddy");
	}

	public Personality personality() {
		return Personality.byId(personality);
	}
}
