package ru.pechenkanow.emeraldbuddy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/**
 * Сам находит, к какому ИИ подключиться (режим auto):
 * 1) Ollama на этом компьютере, 2) LM Studio, 3) бесплатный онлайн-ИИ Pollinations (если разрешён).
 */
public final class AiConnector {
	public record Endpoint(String name, String url, String model, String key, boolean online) {}

	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(1500)).build();
	private static final String POLLINATIONS_URL = "https://text.pollinations.ai/openai";

	private static volatile Endpoint current;
	private static volatile long lastProbe;
	private static volatile int failures;
	private static volatile boolean announced;

	private AiConnector() {}

	public static Endpoint current() {
		return current;
	}

	public static String statusText() {
		PetConfig cfg = PetConfig.get();
		if ("off".equals(cfg.aiMode)) return "выключен (только офлайн-ответы)";
		Endpoint e = current;
		if (e == null && "deepseek".equals(cfg.aiMode) && cfg.deepseekKey.isBlank()) return "DeepSeek выбран, но ключ не введён: /gem ai deepseek key <ключ>";
		if (e == null) return "не найден — отвечаю офлайн (режим " + cfg.aiMode + ")";
		return e.name + " · модель " + e.model + (e.online ? " · онлайн" : " · на этом ПК");
	}

	/** Вызывается при входе в мир: тихо ищет ИИ и радуется, если нашёл. */
	public static void connectInBackground() {
		CompletableFuture.runAsync(() -> {
			Endpoint e = ensure(true);
			if (e != null && !announced) {
				announced = true;
				Minecraft.getInstance().execute(() -> {
					Brain.setExtra(e.name);
					PetEvents.trigger("ai_connected", 0);
					Brain.setExtra("");
				});
			}
		});
	}

	/** Вернуть текущий ИИ, при необходимости поискать заново (не чаще раза в 45 с). */
	public static synchronized Endpoint ensure(boolean force) {
		PetConfig cfg = PetConfig.get();
		if ("off".equals(cfg.aiMode)) {
			current = null;
			return null;
		}
		if (current != null) return current;
		long now = System.currentTimeMillis();
		if (!force && now - lastProbe < 45_000) return null;
		lastProbe = now;
		current = probe(cfg);
		failures = 0;
		if (current != null) EmeraldBuddyClient.LOG.info("ИИ подключён: {} ({})", current.name, current.model);
		return current;
	}

	public static void reconnect() {
		current = null;
		announced = false;
		lastProbe = 0;
		connectInBackground();
	}

	public static void reportSuccess() {
		failures = 0;
	}

	/** После двух ошибок подряд забываем этот ИИ — в следующий раз поищем снова. */
	public static void reportFailure() {
		if (++failures >= 2) {
			current = null;
			failures = 0;
		}
	}

	public static final String DEEPSEEK_URL = "https://api.deepseek.com/chat/completions";

	private static Endpoint deepseek(PetConfig cfg) {
		return new Endpoint("DeepSeek", DEEPSEEK_URL, cfg.deepseekModel.isBlank() ? "deepseek-flash" : cfg.deepseekModel, cfg.deepseekKey, true);
	}

	private static Endpoint probe(PetConfig cfg) {
		// DeepSeek: явно выбран, или в «авто», если введён ключ.
		if (!cfg.deepseekKey.isBlank() && ("deepseek".equals(cfg.aiMode) || "auto".equals(cfg.aiMode))) {
			return deepseek(cfg);
		}
		if ("deepseek".equals(cfg.aiMode)) return null; // выбран DeepSeek, но ключа нет
		if ("manual".equals(cfg.aiMode)) {
			return new Endpoint("свой сервер", cfg.aiUrl, cfg.aiModel, cfg.aiKey, !cfg.aiUrl.contains("localhost") && !cfg.aiUrl.contains("127.0.0.1"));
		}
		// 1. Ollama
		try {
			JsonObject tags = getJson("http://localhost:11434/api/tags");
			JsonArray models = tags.getAsJsonArray("models");
			String model = pickModel(models, "name");
			if (model != null) return new Endpoint("Ollama", "http://localhost:11434/v1/chat/completions", model, "", false);
		} catch (Exception ignored) {}
		// 2. LM Studio
		try {
			JsonObject list = getJson("http://localhost:1234/v1/models");
			String model = pickModel(list.getAsJsonArray("data"), "id");
			if (model != null) return new Endpoint("LM Studio", "http://localhost:1234/v1/chat/completions", model, "", false);
		} catch (Exception ignored) {}
		// 3. Бесплатный онлайн
		if (cfg.aiAllowOnline) {
			return new Endpoint("Pollinations", POLLINATIONS_URL, "openai", cfg.aiKey, true);
		}
		return null;
	}

	private static JsonObject getJson(String url) throws Exception {
		HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(2)).GET().build();
		HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
		if (resp.statusCode() / 100 != 2) throw new RuntimeException("HTTP " + resp.statusCode());
		return JsonParser.parseString(resp.body()).getAsJsonObject();
	}

	/** Берём первую модель для чата (не embedding). */
	private static String pickModel(JsonArray arr, String field) {
		if (arr == null) return null;
		String fallback = null;
		for (JsonElement el : arr) {
			String id = el.getAsJsonObject().get(field).getAsString();
			if (id.toLowerCase().contains("embed")) continue;
			String low = id.toLowerCase();
			if (low.contains("qwen") || low.contains("llama") || low.contains("gemma") || low.contains("mistral")) return id;
			if (fallback == null) fallback = id;
		}
		return fallback;
	}
}
