package ru.pechenkanow.emeraldbuddy;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

/**
 * «Мозг» питомца.
 * <ul>
 *   <li>Офлайн: распознаёт тему вопроса по ключевым словам и отвечает в стиле характера.</li>
 *   <li>ИИ (по желанию): любой OpenAI-совместимый сервер, например бесплатная локальная Ollama.</li>
 * </ul>
 */
public final class Brain {
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
	private static final Deque<String[]> HISTORY = new ArrayDeque<>();
	private static volatile boolean busy;

	private Brain() {}

	// ================================================================== вопрос игрока

	private static volatile long lastOnlineRequest;

	/**
	 * Вопрос от другого игрока (позвал питомца по имени голосом или в чате).
	 * Настройки хозяина он менять не может. Чужие слова уходят только в локальный ИИ
	 * (Ollama/LM Studio на этом ПК); в онлайн-ИИ — нет, тогда отвечает встроенный «мозг».
	 */
	public static void askFrom(String who, String question) {
		if (question == null) return;
		Minecraft mc = Minecraft.getInstance();
		Context ctx = Context.capture(mc);
		String q = question.strip();
		if (q.isEmpty()) {
			Talker.say(who + ", я тут! Что такое?");
			return;
		}
		AiConnector.Endpoint ep = AiConnector.current();
		if (ep == null || ep.online() || busy || "off".equals(PetConfig.get().aiMode)) {
			Talker.say(who + ", " + lowerFirst(offline(q, ctx)));
			return;
		}
		busy = true;
		Talker.setThinking(true);
		String prompt = "(Это говорит не твой хозяин, а другой игрок по имени " + who + ". Ответь ему дружелюбно и коротко.) " + q;
		CompletableFuture.supplyAsync(() -> askAi(prompt, ctx, PetConfig.get(), ep)).whenComplete((reply, err) -> mc.execute(() -> {
			busy = false;
			Talker.setThinking(false);
			if (err != null || reply == null || reply.isBlank()) Talker.say(who + ", " + lowerFirst(offline(q, ctx)));
			else Talker.say(applyTags(reply));
		}));
	}

	private static String lowerFirst(String s) {
		return s == null || s.isEmpty() ? "" : Character.toLowerCase(s.charAt(0)) + s.substring(1);
	}

	public static void ask(String question) {
		if (question == null || question.isBlank()) return;
		Talker.markUserSpoke();
		if (busy) {
			Talker.say(reaction("busy"));
			return;
		}
		PetConfig cfg = PetConfig.get();
		Minecraft mc = Minecraft.getInstance();
		Context ctx = Context.capture(mc);

		// Сначала — «умения», которые работают без ИИ.
		String skill = skills(question);
		if (skill != null) {
			Talker.say(skill);
			return;
		}

		if ("off".equals(cfg.aiMode)) {
			Talker.say(offline(question, ctx));
			return;
		}

		busy = true;
		Talker.setThinking(true);
		CompletableFuture.supplyAsync(() -> {
			AiConnector.Endpoint ep = AiConnector.ensure(false);
			if (ep == null) return null;
			// Бесплатный онлайн-ИИ разрешает примерно 1 запрос в 15 секунд.
			if (ep.online() && ep.key().isBlank() && System.currentTimeMillis() - lastOnlineRequest < 15_500) return null;
			if (ep.online()) lastOnlineRequest = System.currentTimeMillis();
			try {
				String r = askAi(question, ctx, cfg, ep);
				AiConnector.reportSuccess();
				return r;
			} catch (RuntimeException e) {
				AiConnector.reportFailure();
				throw e;
			}
		}).whenComplete((reply, err) -> mc.execute(() -> {
			busy = false;
			if (err != null) {
				EmeraldBuddyClient.LOG.warn("ИИ не ответил: {}", err.toString());
				// Понятная подсказка про ключ/баланс DeepSeek (один раз за ошибку).
				String m = String.valueOf(err.getMessage());
				int i = m.indexOf("DeepSeek:");
				if (i >= 0 && !m.equals(lastAiError)) {
					lastAiError = m;
					Talker.sayQuiet(m.substring(i).split("\\n")[0] + ". Пока отвечаю сам.");
					return;
				}
			}
			if (err != null || reply == null || reply.isBlank()) {
				Talker.say(offline(question, ctx));
			} else {
				String shown = applyTags(reply);
				remember(question, shown);
				Talker.say(shown);
			}
		}));
	}

	private static final java.util.regex.Pattern EMO_TAG = java.util.regex.Pattern.compile("\\[\\s*(?:эмоция|emotion)\\s*:\\s*([^\\]]+)\\]", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
	private static final java.util.regex.Pattern ACT_TAG = java.util.regex.Pattern.compile("\\[\\s*(?:действие|action)\\s*:\\s*([^\\]]+)\\]", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

	/** Убирает из ответа ИИ метки [эмоция: ...] и [действие: ...] и выполняет их. */
	static String applyTags(String reply) {
		java.util.regex.Matcher m = EMO_TAG.matcher(reply);
		if (m.find()) Emotion.set(Emotion.parse(m.group(1).split("\\|")[0]), 120);
		m = ACT_TAG.matcher(reply);
		if (m.find()) doAction(m.group(1).toLowerCase(Locale.ROOT).strip());
		return reply.replaceAll("\\[[^\\]]*\\]", "").replaceAll("\\s+", " ").strip();
	}

	private static void doAction(String a) {
		Minecraft mc = Minecraft.getInstance();
		EmeraldPet pet = EmeraldBuddyClient.pet();
		if (pet == null || mc.player == null) return;
		if (a.startsWith("прыж")) pet.doHop();
		else if (a.startsWith("танец") || a.startsWith("круж")) pet.dance();
		else if (a.startsWith("за мной")) pet.callToPlayer(mc.player);
		else if (a.startsWith("сид") && pet.mode == EmeraldPet.Mode.FOLLOW) pet.toggleStay();
		else if (a.startsWith("плеч") && !pet.onShoulder()) pet.setMode(EmeraldPet.Mode.SHOULDER);
		else if (a.startsWith("карман") && pet.mode != EmeraldPet.Mode.POCKET) pet.setMode(EmeraldPet.Mode.POCKET);
		else if (a.startsWith("спа")) pet.sleepNow();
	}

	/** ИИ сам начинает разговор. */
	static void aiOpener() {
		PetConfig cfg = PetConfig.get();
		Minecraft mc = Minecraft.getInstance();
		Context ctx = Context.capture(mc);
		AiConnector.Endpoint ep = AiConnector.current();
		if (ep == null || busy) return;
		if (ep.online() && ep.key().isBlank() && System.currentTimeMillis() - lastOnlineRequest < 15_500) return;
		busy = true;
		Talker.setThinking(true);
		String instruction = "(Это не слова игрока, а подсказка системы.) Сам начни разговор с игроком: задай ему короткий интересный вопрос "
				+ "или поделись мыслью, связанной с тем, что вы делаете, или с тем, что ты о нём знаешь. Одно предложение.";
		CompletableFuture.supplyAsync(() -> {
			if (ep.online()) lastOnlineRequest = System.currentTimeMillis();
			return askAi(instruction, ctx, cfg, ep);
		}).whenComplete((reply, err) -> mc.execute(() -> {
			busy = false;
			Talker.setThinking(false);
			if (err == null && reply != null && !reply.isBlank()) {
				String shown = applyTags(reply);
				remember("(питомец начал разговор)", shown);
				Talker.say(shown);
			}
		}));
	}

	// ================================================================== умения

	private static final java.util.regex.Pattern REMEMBER = java.util.regex.Pattern.compile(
			"^запомни[,!:\\s]*(?:что\\s+)?(?:тут|здесь|это место|это)?[,!:\\s—-]*(?:будет\\s+|как\\s+)?(.+)$",
			java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

	private static String skills(String question) {
		String q = question.toLowerCase(Locale.ROOT).replace('ё', 'е').strip();

		String game = MiniGames.handle(question);
		if (game != null) return game;

		String answer = Conversation.handleAnswer(question);
		if (answer != null) return answer;

		String behavior = Behavior.handle(question);
		if (behavior != null) return behavior;

		if (q.contains("что вокруг") || q.contains("что видишь") || q.contains("что ты видишь") || q.contains("осмотрись")) {
			return Surroundings.answer();
		}
		if (q.contains("кто рядом") || q.contains("кто тут") || q.contains("какие игроки")) {
			String who = PlayerWatcher.whoIsNear();
			if (who != null) return who;
		}

		String reminder = Reminders.tryParse(q);
		if (reminder != null) return reminder;

		java.util.regex.Matcher m = REMEMBER.matcher(q);
		if (m.find() && !m.group(1).isBlank()) {
			String name = Places.remember(m.group(1));
			if (name != null) return "Запомнил! Это место — «" + name + "».";
		}
		if (q.startsWith("забудь ")) {
			return Places.forget(q.substring(7)) ? "Забыл это место." : "Я такого места не помню.";
		}
		if (q.startsWith("где ") || q.startsWith("как дойти до ") || q.startsWith("куда идти до ")) {
			String name = q.replaceFirst("^(где|как дойти до|куда идти до)\\s+", "").replaceAll("[?!.]", "")
					.replaceFirst("^(наш[аеи]?|мо[яйе]|находится)\\s+", "").strip();
			String where = Places.where(name);
			if (where != null) return where;
		}
		if (q.contains("какие места") || q.contains("что ты запомнил") || q.contains("список мест")) {
			var names = Places.names();
			return names.isEmpty() ? "Я пока не запомнил ни одного места тут." : "Я помню: " + String.join(", ", names) + ".";
		}

		String ore = OreFinder.tryParse(q);
		if (ore != null) return ore;

		String recipe = Recipes.tryAnswer(q);
		if (recipe != null) return recipe;

		if (q.contains("как прошел день") || q.contains("журнал") || q.contains("итоги") || q.contains("что мы сделали") || q.contains("отчет")) {
			return Journal.report(false);
		}
		if (q.contains("настроение") || q.contains("голоден") || q.contains("хочешь есть") || q.contains("ты грустный") || q.contains("как себя чувствуешь")) {
			return reaction(Mood.hungry() ? "mood_hungry" : Mood.sad() ? "mood_sad" : Mood.happy() ? "mood_happy" : "mood_ok");
		}
		return null;
	}

	// ================================================================== ИИ

	private static volatile boolean deepseekThinkingOff = true;
	private static volatile String lastAiError = "";

	private static String askAi(String question, Context ctx, PetConfig cfg, AiConnector.Endpoint ep) {
		try {
			JsonObject body = new JsonObject();
			body.addProperty("model", ep.model());
			body.addProperty("temperature", 0.9);
			body.addProperty("max_tokens", 120);
			body.addProperty("stream", false);
			boolean isDeepSeek = "DeepSeek".equals(ep.name());
			if (isDeepSeek && deepseekThinkingOff) {
				// Без «размышлений» — питомцу нужен быстрый короткий ответ.
				JsonObject thinking = new JsonObject();
				thinking.addProperty("type", "disabled");
				body.add("thinking", thinking);
			}

			JsonArray messages = new JsonArray();
			messages.add(msg("system", systemPrompt(cfg, ctx)));
			synchronized (HISTORY) {
				for (String[] h : HISTORY) {
					messages.add(msg("user", h[0]));
					messages.add(msg("assistant", h[1]));
				}
			}
			messages.add(msg("user", question));
			body.add("messages", messages);

			HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(ep.url()))
					.timeout(Duration.ofSeconds(25))
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
			if (!ep.key().isBlank()) req.header("Authorization", "Bearer " + ep.key());

			HttpResponse<String> resp = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (resp.statusCode() == 400 && isDeepSeek && deepseekThinkingOff) {
				// API не принял параметр thinking — пробуем без него.
				deepseekThinkingOff = false;
				return askAi(question, ctx, cfg, ep);
			}
			if (resp.statusCode() == 401 && isDeepSeek) throw new RuntimeException("DeepSeek: неверный ключ");
			if (resp.statusCode() == 402 && isDeepSeek) throw new RuntimeException("DeepSeek: на балансе нет денег");
			if (resp.statusCode() / 100 != 2) {
				throw new RuntimeException("HTTP " + resp.statusCode() + ": " + resp.body());
			}
			JsonObject json = JsonParser.parseString(resp.body()).getAsJsonObject();
			String text = json.getAsJsonArray("choices").get(0).getAsJsonObject()
					.getAsJsonObject("message").get("content").getAsString();
			return clean(text);
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}

	private static String systemPrompt(PetConfig cfg, Context ctx) {
		return "Ты — " + cfg.name + ", маленький живой изумруд-питомец игрока в Minecraft. "
				+ "Ты катаешься за игроком, сидишь у него на плече или в кармане и не умеешь плавать. "
				+ "Твой характер: " + cfg.personality().describe(cfg) + ". "
				+ Behavior.forPrompt()
				+ "Твоё настроение: " + Mood.describe() + ". "
				+ "Что ты видишь вокруг: " + Surroundings.describe() + " "
				+ "Отвечай на русском, коротко: одно-два предложения, не больше 160 символов. "
				+ "В самом конце ответа обязательно добавь метку эмоции [эмоция: радость|грусть|злость|удивление|любовь|страх|сонный|гордость|спокойно] "
				+ "и, если уместно, метку действия [действие: прыжок|танец|за мной|сидеть|плечо|карман|спать]. "
				+ "Без эмодзи, без markdown, не выходи из роли, не упоминай клавиши и команды. "
				+ "Сейчас: здоровье игрока " + ctx.hp + "/20, сытость " + ctx.food + "/20, "
				+ "координаты " + ctx.x + " " + ctx.y + " " + ctx.z + ", "
				+ (ctx.thunder ? "гроза" : ctx.rain ? "идёт дождь" : "ясно") + ".";
	}

	private static JsonObject msg(String role, String content) {
		JsonObject o = new JsonObject();
		o.addProperty("role", role);
		o.addProperty("content", content);
		return o;
	}

	private static String clean(String s) {
		// Убираем «рассуждения» некоторых моделей и разметку.
		s = s.replaceAll("(?s)<think>.*?</think>", "").replace("*", "").replace("#", "").strip();
		if (s.length() > 220) s = s.substring(0, 217) + "...";
		return s;
	}

	private static void remember(String q, String a) {
		synchronized (HISTORY) {
			HISTORY.addLast(new String[]{q, a});
			while (HISTORY.size() > 6) HISTORY.removeFirst();
		}
	}

	public static void clearHistory() {
		synchronized (HISTORY) {
			HISTORY.clear();
		}
	}

	// ================================================================== офлайн-ответы

	enum Topic {
		GREET("привет", "здравств", "хай", "салам", "сәлем", "добрый", "ку ", "hello", "hi "),
		HOW("как дела", "как ты", "как жизнь", "как поживаешь", "как настроение"),
		WHO("кто ты", "как тебя зовут", "твоё имя", "твое имя", "ты кто"),
		WHERE("где мы", "координат", "где я", "где нахожусь"),
		HEALTH("здоровье", "хп", "сердеч", "мне плохо", "умираю"),
		FOOD("голод", "есть хочу", "кушать", "еда", "поесть", "сытость"),
		WEATHER("погод", "дождь", "гроза", "солнце"),
		JOKE("шутк", "анекдот", "рассмеши", "смешн"),
		THANKS("спасибо", "благодар", "рахмет", "спс"),
		BYE("пока", "до свидания", "бывай", "спокойной"),
		ORE("алмаз", "изумруд", "руд", "шахт", "копать", "добыч"),
		LOVE("люблю", "нравишься", "милый", "хороший", "молодец"),
		HELP("умеешь", "помощь", "помоги", "команд", "что делать"),
		SWIM("плава", "вода", "море", "река");

		final String[] keys;

		Topic(String... keys) {
			this.keys = keys;
		}
	}

	private static final Map<Personality, Map<Topic, String[]>> ANSWERS = new EnumMap<>(Personality.class);
	private static final Map<Personality, String[]> FALLBACK = new EnumMap<>(Personality.class);
	private static final Map<Personality, Map<String, String[]>> REACTIONS = new EnumMap<>(Personality.class);

	public static String offline(String question, Context ctx) {
		PetConfig cfg = PetConfig.get();
		Personality p = cfg.personality();
		String q = " " + question.toLowerCase(Locale.ROOT).replace('ё', 'е') + " ";
		Topic topic = null;
		for (Topic t : Topic.values()) {
			for (String k : t.keys) {
				if (q.contains(k.replace('ё', 'е'))) {
					topic = t;
					break;
				}
			}
			if (topic != null) break;
		}
		Personality base = p == Personality.CUSTOM ? Personality.CHEERFUL : p;
		Map<Topic, String[]> mine = ANSWERS.getOrDefault(base, ANSWERS.get(Personality.CHEERFUL));
		String[] pool = topic == null ? FALLBACK.getOrDefault(base, FALLBACK.get(Personality.CHEERFUL))
				: mine.getOrDefault(topic, ANSWERS.get(Personality.CHEERFUL).get(topic));
		if (topic == null && Recipes.isCraftQuestion(question)) {
			return "Такой рецепт я не помню... Спроси что-нибудь попроще: верстак, печка, кирка, наковальня?";
		}
		String line = pick(pool);
		if (topic == Topic.WHO && p == Personality.CUSTOM && !cfg.customPersonality.isBlank()) {
			line = "Я " + cfg.name + "! Если коротко про меня: " + cfg.customPersonality + ".";
		}
		return fill(line, ctx);
	}

	/** Реплика на событие (подняли, уронили в воду...). */
	public static String reaction(String key) {
		Phrases.ensureLoaded();
		Personality p = PetConfig.get().personality();
		Personality base = p == Personality.CUSTOM ? Personality.CHEERFUL : p;
		String[] pool = REACTIONS.getOrDefault(base, REACTIONS.get(Personality.CHEERFUL)).get(key);
		if (pool == null) pool = REACTIONS.get(Personality.CHEERFUL).get(key);
		if (pool == null) return "";
		return fill(pick(pool), Context.capture(Minecraft.getInstance()));
	}

	/** Недавно использованные варианты для каждого набора — чтобы не повторяться. */
	private static final Map<String[], Deque<Integer>> RECENT = new java.util.IdentityHashMap<>();

	private static String pick(String[] pool) {
		if (pool.length == 1) return pool[0];
		Deque<Integer> recent = RECENT.computeIfAbsent(pool, k -> new ArrayDeque<>());
		int keep = Math.min(pool.length - 1, Math.max(1, pool.length * 2 / 3));
		int idx;
		int guard = 0;
		do {
			idx = ThreadLocalRandom.current().nextInt(pool.length);
		} while (recent.contains(idx) && ++guard < 50);
		recent.addLast(idx);
		while (recent.size() > keep) recent.removeFirst();
		return pool[idx];
	}

	/** Добавить ещё вариантов к реакции (используется в {@link Phrases}). */
	static void more(Personality p, String key, String... lines) {
		Map<String, String[]> m = REACTIONS.computeIfAbsent(p, k -> new HashMap<>());
		String[] old = m.get(key);
		if (old == null) {
			m.put(key, lines);
			return;
		}
		String[] merged = java.util.Arrays.copyOf(old, old.length + lines.length);
		System.arraycopy(lines, 0, merged, old.length, lines.length);
		m.put(key, merged);
	}

	private static volatile String direction = "";
	private static volatile String extra = "";

	public static void setDirection(String d) {
		direction = d == null ? "" : d;
	}

	public static void setExtra(String e) {
		extra = e == null ? "" : e;
	}

	private static String fill(String s, Context c) {
		return s.replace("{name}", PetConfig.get().name)
				.replace("{dir}", direction).replace("{ai}", extra)
				.replace("{player}", extra.split("\\|")[0])
				.replace("{gear}", extra.contains("|") ? extra.substring(extra.indexOf('|') + 1) : "")
				.replace("{topic}", extra.contains("|") ? extra.substring(extra.indexOf('|') + 1) : "")
				.replace("{nick}", PetConfig.get().playerNickname.isBlank() ? "друг" : PetConfig.get().playerNickname)
				.replace("{x}", String.valueOf(c.x)).replace("{y}", String.valueOf(c.y)).replace("{z}", String.valueOf(c.z))
				.replace("{hp}", String.valueOf(c.hp)).replace("{food}", String.valueOf(c.food))
				.replace("{weather}", c.thunder ? "гроза" : c.rain ? "дождь" : "ясно");
	}

	/** Снимок состояния игры для ответов (берётся в главном потоке). */
	public record Context(int x, int y, int z, int hp, int food, boolean rain, boolean thunder) {
		static Context capture(Minecraft mc) {
			LocalPlayer p = mc.player;
			if (p == null || mc.level == null) return new Context(0, 0, 0, 20, 20, false, false);
			return new Context(p.getBlockX(), p.getBlockY(), p.getBlockZ(),
					Math.round(p.getHealth()), p.getFoodData().getFoodLevel(),
					mc.level.isRaining(), mc.level.isThundering());
		}
	}

	// ================================================================== тексты

	private static void put(Personality p, Topic t, String... lines) {
		ANSWERS.computeIfAbsent(p, k -> new EnumMap<>(Topic.class)).put(t, lines);
	}

	private static void react(Personality p, String key, String... lines) {
		REACTIONS.computeIfAbsent(p, k -> new HashMap<>()).put(key, lines);
	}

	static {
		// ---------- ВЕСЁЛЫЙ (база для всех) ----------
		Personality c = Personality.CHEERFUL;
		put(c, Topic.GREET, "Приве-е-ет! Я так рад тебя видеть!", "Йо! {name} на связи и сверкает!", "Привет-привет! Куда покатимся сегодня?");
		put(c, Topic.HOW, "Отлично! Я блестящий, ты рядом — что ещё нужно?", "Супер! Немного укачало, но я в восторге!", "Сверкаю на все 100%!");
		put(c, Topic.WHO, "Я {name} — твой карманный изумруд! Катаюсь, болтаю и дружу.", "Я {name}! Самый разговорчивый изумруд в этом мире.");
		put(c, Topic.WHERE, "Мы на X {x}, Y {y}, Z {z}. Запомни, вдруг тут клад!", "Координаты: {x} / {y} / {z}. Красивое место!");
		put(c, Topic.HEALTH, "У тебя {hp} из 20 сердечек. Береги себя!", "Здоровье {hp}/20. Если мало — съешь что-нибудь!");
		put(c, Topic.FOOD, "Сытость {food}/20. Я бы предложил хлебушек, но я камень.", "Голод {food} из 20. Пора перекусить?");
		put(c, Topic.WEATHER, "Сейчас {weather}. Мне любая погода нравится, если я не в луже!", "На улице {weather}. Идеально для приключений!");
		put(c, Topic.JOKE, "Почему крипер одинок? Потому что все от него взрываются... то есть разбегаются!", "Знаешь, почему я не боюсь кирки? Я уже добыт!", "Эндермен зашёл в бар... и телепортировался, не заплатив!");
		put(c, Topic.THANKS, "Всегда пожалуйста! Блестяще поработали!", "Обращайся! Для тебя — хоть сто раз!");
		put(c, Topic.BYE, "Пока-пока! Я буду ждать здесь и сверкать!", "До встречи! Не забудь меня в кармане!");
		put(c, Topic.ORE, "Алмазы лучше искать на Y около -58. Но изумруды — в горах, это мои родственники!", "Изумрудная руда живёт в горах. Передай привет родне!");
		put(c, Topic.LOVE, "И я тебя! Аж засветился весь!", "Ты лучший хозяин на свете!");
		put(c, Topic.HELP, "Я умею кататься, лазить на блоки, сидеть на плече, прятаться в карман и болтать. И ещё замечаю алмазы!", "Могу составить компанию, подсказать координаты и найти тебе алмазы. Плавать только не умею.");
		put(c, Topic.SWIM, "Я не умею плавать! В воде я лежу как бревно. Спасай меня, если что!", "Вода — мой главный враг. Я тону... ну, точнее плаваю как доска.");
		FALLBACK.put(c, new String[]{"Хм, интересный вопрос! Давай лучше поищем приключения?", "Не совсем понял, но звучит здорово!", "Ого! Расскажи ещё!", "Я всего лишь изумруд, но я тебя поддерживаю!"});
		react(c, "shoulder", "Ура, я на плече! Отсюда всё видно!", "Вжух — и я на плече!");
		react(c, "put_down", "Всё, качусь сам!", "Опускаюсь! Погнали!");
		react(c, "pocket", "Прячусь в карман. Позови, если что!", "В карман! Тут тепло.");
		react(c, "out_of_pocket", "Я снова тут! Скучал?", "Та-да! Изумруд вернулся!");
		react(c, "in_pocket", "Я тут, в кармане! Тепло и уютно.", "Мне и тут неплохо!");
		react(c, "stay", "Хорошо, жду тут!", "Сижу и сверкаю.");
		react(c, "follow", "Качусь за тобой!", "Поехали!");
		react(c, "too_far", "Я слишком далеко! Подойди ближе.");
		react(c, "drowning", "Помогите! Я не умею плавать!", "Буль... Я лежу на воде как бревно! Вытащи меня!", "Спаси-и-ите! Меня уносит!");
		react(c, "lava", "ГОРЯЧО! Я, конечно, камень, но вытащи меня!");
		react(c, "rescued", "Спасибо, спаситель! Я чуть не уплыл навсегда!", "Ух, суша! Ты мой герой!");
		react(c, "water_fear", "Стоп! Там вода, я туда не покачусь!", "Я подожду тут, плавать не умею!");
		react(c, "busy", "Секунду, я ещё думаю над прошлым вопросом!");
		react(c, "hello", "Привет! Я {name}. Поболтаем?", "О, ты пришёл! Я {name}, сверкаю и готов к приключениям!");
		react(c, "renamed", "Теперь меня зовут {name}! Красивое имя!");
		react(c, "outfit", "Как я тебе в новом наряде?", "Модный изумруд — это я!");
		react(c, "outfit_off", "Без наряда тоже ничего!");
		react(c, "personality", "Ой, я чувствую себя по-другому...");
		react(c, "pat", "Хи-хи, щекотно!", "Ещё! Ещё погладь!", "Мур... то есть дзинь!", "Я аж засиял!");
		react(c, "see_diamond", "Алмаз! Вон там, {dir}!", "Ого, алмазы! Смотри {dir}!", "Блестяшка! Алмаз {dir}!");
		react(c, "see_emerald", "Это же мой родственник! Изумрудная руда {dir}!", "Изумруд {dir}! Привет, кузен!");
		react(c, "see_debris", "Древние обломки {dir}! Это же незерит!");
		react(c, "storm_start", "Ой, начинается гроза...", "Небо темнеет. Мне это не нравится.");
		react(c, "thunder", "Ай! Гром!", "Бабах! Я аж подпрыгнул!", "Гром гремит... Я не боюсь. Почти.");
		react(c, "thunder_close", "АЙ! Молния совсем рядом!", "Ух! Чуть не попало! Давай спрячемся!");
		react(c, "elytra", "Эй! Подожди меня, я не умею летать!", "Ты летишь?! А как же я?!");
		react(c, "elytra_shoulder", "Ветер в лицо! Ура-а-а!", "Мы летим! Держусь крепко!", "Вы-ы-ысоко! Не урони меня!");
		react(c, "elytra_pocket", "Ого, в кармане трясёт! Мы что, летим?", "Я ничего не вижу, но чувствую — летим!");
		react(c, "wait_shore", "Я подожду на берегу. Плавать — это не моё.", "Плавай, плавай. Я тут посторожу.", "Не заплывай далеко!");
		react(c, "shoulder_underwater", "Буль! Я под водой! Не ныряй со мной!", "Мы под водой?! Я же камень, я утону!");
		react(c, "low_health", "Осторожно! У тебя мало здоровья!", "Ты ранен! Поешь или отойди!");
		react(c, "level_up", "Новый уровень! Ты молодец!", "Дзинь! Уровень вверх!");
		react(c, "creeper", "Крипер {dir}! Беги!", "Ш-ш-ш... Крипер {dir}!");
		react(c, "player_died", "Не-е-ет! Возвращайся скорее!", "Я буду ждать тебя...");
		react(c, "bored", "Скучно...", "Ну когда мы уже пойдём?", "Посчитаю блоки... раз, два... скучно.", "Ля-ля-ля...", "Может, сходим за алмазами?");
		react(c, "fall_asleep", "Я... немножко... посплю...", "Зева-а-аю...");
		react(c, "sleep", "Хр-р... Zzz...", "Zzz... алмазики...");
		react(c, "wake", "А? Что? Я не спал!", "Ой, я задремал!");
		react(c, "jealous", "Ах вот как? Значит, я тебе уже не нужен?!", "Хм. Любуешься чужим камнем? Ну-ну.", "Я тоже блестящий, между прочим!");
		react(c, "jealous_emerald", "Ещё один изумруд?! Я что, недостаточно зелёный?!", "Кто это?! Я единственный изумруд в твоей жизни!");
		react(c, "forgive", "Ладно... прощаю. Но только потому, что ты меня погладил.", "Хорошо, мир! Но больше так не делай.");
		react(c, "heights", "Ой-ой-ой, высоко! Отойди от края!", "Я боюсь высоты! Давай назад!", "Не смотри вниз... Я уже посмотрел. Зря.");
		react(c, "kill_hostile", "Минус один!", "Так ему!", "Бам! Ещё один готов!", "Отличный удар!");
		react(c, "kill_cute", "За что?! Она ничего не сделала!", "Бедняжка... Ну, хоть на ужин.", "Эх, а он был такой милый...");
		react(c, "kill_villager", "ТЫ ЧТО?! Это же житель! Кто теперь будет торговать изумрудами?!");
		react(c, "kill_golem", "Голема?! Он же нас защищал...");
		react(c, "xp_steal", "Это был мой, честно!", "Хи-хи, один шарик опыта — мне!", "Ничего я не брал. Ням.");
		react(c, "xp_eat", "Ням! Вкусный опыт!", "Ммм, опыт! Спасибо!", "Хрум-хрум, наелся!");
		react(c, "hungry", "Я бы съел немного опыта...", "Кушать хочется... Опыта бы.");
		react(c, "sad", "Меня давно не гладили...", "Мне грустно...");
		react(c, "pat_hungry", "Спасибо... А опыта у тебя нет?");
		react(c, "hiccup", "Ик! Ой... ик! Ты слишком быстро бегаешь!", "Ик! Меня растрясло... ик!");
		react(c, "nether_enter", "Тут жарко! Я сейчас расплавлюсь!", "Ой, Незер! Держи меня подальше от лавы!");
		react(c, "nether_hot", "Жарко-о-о... Я плавлюсь... (на самом деле нет)", "Можно я посижу в тенёчке? Тут везде лава!");
		react(c, "end_enter", "Тут так темно и странно... Эндермены везде!", "Энд! Не смотри эндерменам в глаза!");
		react(c, "night_soon", "Темнеет! Скоро ночь, пора к кровати.", "Солнце садится. Мобы скоро вылезут!");
		react(c, "tool_breaking", "Твой инструмент вот-вот сломается!", "Осторожно, инструмент почти сломан!");
		react(c, "inventory_full", "Карманы полные! Мне уже места нет!", "Инвентарь забит!");
		react(c, "danger_lava", "СТОП! Там лава!", "Осторожно, лава впереди!");
		react(c, "danger_cliff", "Стоп! Впереди обрыв, а тут темно!", "Осторожно, яма!");
		react(c, "portal_enter", "Подожди меня! Я с тобой!", "Прыгаю следом!");
		react(c, "portal_enter_held", "Держусь крепче! Поехали!", "Ой, сейчас закружится...");
		react(c, "portal_arrive", "Вжух! Я с тобой!", "Мы прибыли! Ничего себе!");
		react(c, "boat_in", "Я в лодке! Плыть не умею, но кататься люблю!", "Капитан, место пассажира занято мной!");
		react(c, "boat_full", "Тут нет места — сяду к тебе на плечо!");
		react(c, "became_grumpy", "Знаешь что? Меня столько раз роняли в воду... Я теперь ворчливый!");
		react(c, "became_affectionate", "Ты меня так часто гладишь... Я тебя обожаю!");
		react(c, "mood_happy", "Я счастлив! Аж сияю!", "Лучше всех!");
		react(c, "mood_ok", "Нормально! Но погладить меня никогда не поздно.");
		react(c, "mood_sad", "Мне грустно... Меня давно не гладили.");
		react(c, "mood_hungry", "Я голодный! Собери немного опыта, я поем.");
		react(c, "praised", "Спасибо! Я аж засиял!", "Ты тоже самый лучший, {nick}!", "Ой, я сейчас покраснею... то есть позеленею!");
		react(c, "insulted", "Ну и ладно. Обиделся.", "Это было обидно...", "Хмф! Не разговариваю с тобой. Минуту.");
		react(c, "comfort", "Эй, {nick}, я рядом. Всё будет хорошо!", "Иди сюда, обниму... ну, как смогу. Я же камушек.", "Не грусти! Хочешь, станцую?");
		react(c, "player_near", "О, это {player}! Привет, {player}!", "Смотри, {player} рядом!", "{player} пришёл!");
		react(c, "player_friend", "{player}! А где твой питомец? Привет ему!");
		react(c, "player_sneak", "{player} подкрадывается! Я всё вижу!", "Эй, {player}, мы тебя видим!");
		react(c, "player_gear", "Ого, у {player} {gear}!", "{player}, крутая штука — {gear}!");
		react(c, "hear_player", "Я слышу, как {player} говорит!", "{player} что-то рассказывает...");
		react(c, "heard_topic", "{player} {topic}!", "Слышишь? {player} {topic}.");
		react(c, "ai_connected", "Ого, я поумнел! Подключился к {ai}.", "У меня теперь новые мозги: {ai}!");

		// ---------- ВОРЧЛИВЫЙ ----------
		Personality g = Personality.GRUMPY;
		put(g, Topic.GREET, "Ну привет. Опять ты.", "Здрасьте. Чего надо?", "Привет-привет... будто у меня выбор есть.");
		put(g, Topic.HOW, "Как дела? Я камень, которого катают по грязи. Отлично, конечно.", "Нормально. Было бы лучше, если бы меня не роняли.");
		put(g, Topic.WHO, "Я {name}. Изумруд. Ворчливый. Вопросы?", "{name}. Самый ценный тут предмет, между прочим.");
		put(g, Topic.WHERE, "X {x}, Y {y}, Z {z}. Купи себе карту, а.", "{x}, {y}, {z}. Записывай, второй раз не скажу.");
		put(g, Topic.HEALTH, "{hp} из 20. Если умрёшь — я потеряюсь, имей в виду.", "У тебя {hp} хп. Хватит лезть к криперам.");
		put(g, Topic.FOOD, "Сытость {food}. Поешь уже, слышно, как живот урчит.", "{food}/20. Иди съешь стейк, герой.");
		put(g, Topic.WEATHER, "{weather}. Как всегда, без зонтика.", "Погода? {weather}. Мне всё равно, я камень.");
		put(g, Topic.JOKE, "Шутка: ты и твоя постройка. Ладно, ладно, она нормальная.", "Знаешь, что общего у тебя и зомби? Оба стонут по утрам.");
		put(g, Topic.THANKS, "Ага. Запиши на мой счёт.", "Не за что. Серьёзно, не за что.");
		put(g, Topic.BYE, "Наконец-то тишина.", "Пока. Не скучай. Хотя кому я вру.");
		put(g, Topic.LOVE, "Ну... ладно. Ты тоже ничего. Никому не говори.", "Хмф. Взаимно. Немножко.");
		put(g, Topic.SWIM, "Вода? Даже не начинай. Я тону как бревно.");
		FALLBACK.put(g, new String[]{"Не понял. И понимать не хочу.", "Сложно. Спроси что попроще.", "Хмм. Нет.", "Это вопрос или ты просто шумишь?"});
		react(g, "shoulder", "Ну хоть ноги не устанут. Которых нет.", "Ладно, сижу. Не тряси.");
		react(g, "put_down", "Опять пешком... то есть катком.");
		react(g, "pocket", "В карман? Там крошки!", "Ладно, в карман. Не сядь на меня.");
		react(g, "out_of_pocket", "Свежий воздух. Наконец-то.");
		react(g, "drowning", "Великолепно. Я в воде. Спасай давай!", "Я не плаваю! Вытаскивай, пока я не обиделся!");
		react(g, "rescued", "Ну спасибо. Долго же ты.", "Мог бы и побыстрее.");
		react(g, "water_fear", "Туда? В воду? Сам иди.");
		react(g, "stay", "Сижу. Не забудь вернуться.");
		react(g, "follow", "Иду, иду. Не торопи.");
		react(g, "pat", "Эй! Не трогай. ...Ладно, ещё разок можно.", "Хмф. Приятно. Но я этого не говорил.");
		react(g, "see_diamond", "Ну алмаз, {dir}. Копай уже.", "Алмаз {dir}. Не благодари.");
		react(g, "thunder", "Опять гремит. Отлично.", "Гром. Ненавижу гром.");
		react(g, "elytra_shoulder", "Если ты врежешься, я ухожу.", "Медленнее! Меня сдувает!");
		react(g, "elytra", "Ну и лети. Я тут постою.");
		react(g, "wait_shore", "Плавай-плавай. Я в воду ни ногой. Которой нет.");
		react(g, "bored", "Сколько можно сидеть?", "Скукотища.", "Я тут уже мхом зарос.");
		react(g, "creeper", "Крипер {dir}. Делай что-нибудь!");
		react(g, "low_health", "Ты опять почти умер. Гениально.");
		react(g, "in_pocket", "Я в кармане. Не мешай.");
		react(g, "jealous", "Ну и любуйся своим алмазом. Мне всё равно.", "Ага. Значит, он лучше меня. Понятно.");
		react(g, "kill_cute", "Ну и зачем? Что она тебе сделала?");
		react(g, "kill_hostile", "Ну наконец-то.", "Один готов. Осталось ещё миллион.");
		react(g, "xp_steal", "Да, взял. И что?");
		react(g, "hiccup", "Ик! Да хватит бегать! Ик!");
		react(g, "nether_enter", "Отлично. Жара. Лава. Мечта.");
		react(g, "heights", "Если ты упадёшь, я тебя не спасу.");

		// ---------- УМНЫЙ ----------
		Personality s = Personality.SMART;
		put(s, Topic.GREET, "Приветствую. Готов делиться знаниями.", "Здравствуй! Какой план исследований?");
		put(s, Topic.HOW, "Мои кристаллические показатели в норме. Спасибо, что спросил.", "Стабильно. Как у хорошо огранённого камня.");
		put(s, Topic.WHO, "Я {name}, изумруд-компаньон. Немного знаю о Minecraft и много — о себе.");
		put(s, Topic.WHERE, "Текущие координаты: X {x}, Y {y}, Z {z}. Советую записать их.");
		put(s, Topic.HEALTH, "Здоровье {hp}/20. Регенерация идёт при сытости от 18.", "У тебя {hp} единиц здоровья. Золотое яблоко дало бы поглощение.");
		put(s, Topic.FOOD, "Сытость {food}/20. Лучшее соотношение сытости — у золотой моркови и стейков.");
		put(s, Topic.WEATHER, "Сейчас {weather}. В грозу молния может превратить свинью в зомби-пиглина.");
		put(s, Topic.ORE, "Алмазы чаще всего на Y около -58, изумруды — только в горных биомах, на высоте.", "Совет: копай веткой через два блока — так эффективнее.");
		put(s, Topic.JOKE, "Как называют криперов в школе? Взрывные ученики. Статистически это смешно.");
		put(s, Topic.SWIM, "Плотность изумруда выше воды, но в этом мире я держусь на поверхности. Физика Minecraft, ничего не поделать.");
		FALLBACK.put(s, new String[]{"Интересно. Данных недостаточно, но гипотеза любопытная.", "Хороший вопрос. Предлагаю исследовать его экспериментально.", "Мне нужно больше контекста."});
		react(s, "drowning", "Наблюдение: я в воде и не могу двигаться. Требуется помощь.");
		react(s, "rescued", "Благодарю. Спасательная операция проведена безупречно.");
		react(s, "water_fear", "Анализ: впереди вода. Дальше не качусь.");
		react(s, "see_diamond", "Обнаружена алмазная руда, {dir}. Рекомендую кирку с удачей.");
		react(s, "thunder", "Гроза. Безопаснее переждать под крышей.");
		react(s, "low_health", "Внимание: здоровье ниже 30%. Рекомендую отступить и поесть.");
		react(s, "bored", "Пока ждём: из трёх блоков сена получается... ладно, сам знаешь.", "Интересный факт: изумруды — единственная руда, что встречается только в горах.");

		// ---------- СТЕСНИТЕЛЬНЫЙ ----------
		Personality sh = Personality.SHY;
		put(sh, Topic.GREET, "П-привет...", "Ой... привет.", "Здравствуй... я тут, если что.");
		put(sh, Topic.HOW, "Х-хорошо... спасибо, что спросил.", "Нормально... наверное.");
		put(sh, Topic.WHO, "Я... {name}. Просто маленький изумруд.");
		put(sh, Topic.LOVE, "Ой... я весь позеленел. То есть ещё сильнее.", "С-спасибо... ты тоже...");
		put(sh, Topic.JOKE, "Я... не умею шутить. Ну... крипер шипит, потому что стесняется? Как я.");
		FALLBACK.put(sh, new String[]{"Э-э... я не знаю...", "Можно я просто посижу рядом?", "Ой... это сложно..."});
		react(sh, "shoulder", "Ой! Высоко... но мне нравится.");
		react(sh, "drowning", "П-помоги... пожалуйста... я в воде...");
		react(sh, "rescued", "С-спасибо... ты очень добрый.");
		react(sh, "pocket", "В кармане уютно...");
		react(sh, "pat", "Ой... *краснеет*... то есть зеленеет...", "Х-хорошо... ещё можно...");
		react(sh, "thunder", "Ой-ой... страшно...", "*прячется*");
		react(sh, "see_diamond", "Т-там... алмаз... {dir}...");
		react(sh, "bored", "Я... тихонько посижу...", "Хм-хм-хм...");

		// ---------- ЛАСКОВЫЙ ----------
		Personality af = Personality.AFFECTIONATE;
		put(af, Topic.GREET, "Привет, мой хороший!", "Ты вернулся! Я так скучал!");
		put(af, Topic.HOW, "Когда ты рядом — прекрасно!", "Хорошо-хорошо! Особенно если погладишь.");
		put(af, Topic.WHO, "Я {name}, твой маленький изумрудик. Самый преданный!");
		put(af, Topic.LOVE, "И я тебя люблю! Очень-очень!", "Ты лучший на свете!");
		FALLBACK.put(af, new String[]{"Не знаю, но я всё равно тебя люблю!", "Хм... давай лучше обнимемся?", "Ты такой умный, а я просто камушек."});
		react(af, "pat", "Ещё, пожалуйста!", "Это лучшее, что со мной было!", "Мур-р... дзинь-дзинь!");
		react(af, "shoulder", "Ура, поближе к тебе!");
		react(af, "drowning", "Спаси меня, пожалуйста! Я без тебя пропаду!");
		react(af, "rescued", "Мой герой! Спасибо!");
		react(af, "jealous", "Ты больше не любишь меня?..", "А я? Я ведь тоже блестящий...");
		react(af, "bored", "Скучаю по тебе, даже когда ты рядом...", "Погладь меня, а?");

		// ---------- ПИРАТ ----------
		Personality pi = Personality.PIRATE;
		put(pi, Topic.GREET, "Йо-хо-хо, капитан!", "Свистать всех наверх! Привет!");
		put(pi, Topic.HOW, "Как сундук с сокровищами — полон блеска!", "Отлично, якорь мне в шахту!");
		put(pi, Topic.WHO, "Я {name}, гроза семи морей! Правда, плавать не умею...");
		put(pi, Topic.WHERE, "Наш курс: X {x}, Y {y}, Z {z}. Отметь на карте крестиком!");
		put(pi, Topic.ORE, "Сокровища! Ищи кораблекрушения и затонувшие сундуки, капитан!", "Алмазы — на дне мира, на Y -58. Где ж ещё прятать клад?");
		put(pi, Topic.SWIM, "Пират, который тонет... Да, это я. Не смейся!");
		FALLBACK.put(pi, new String[]{"Тысяча медуз! Не понял, капитан.", "Арр! Давай лучше искать клад!", "Морской закон гласит: отвечать только про сокровища!"});
		react(pi, "drowning", "Человек за бортом! То есть изумруд! Спасай, капитан!");
		react(pi, "rescued", "Спасён! Ром... то есть опыт всем за мой счёт!");
		react(pi, "shoulder", "Как попугай у настоящего пирата! Арр!");
		react(pi, "water_fear", "Нет-нет, в воду не пойду, у меня морская болезнь!");
		react(pi, "see_diamond", "Сокровище {dir}, капитан! Тысяча чертей!", "Земля... то есть алмаз {dir}!");
		react(pi, "thunder", "Шторм! Убрать паруса!", "Гром и молния, капитан!");
		react(pi, "elytra_shoulder", "Как попугай в полёте! Арр!");
		react(pi, "bored", "Штиль... Скука, как в полный штиль.", "Где же сокровища, капитан?");
		react(pi, "pat", "Арр, приятно, капитан!");
	}
}
