package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Меню питомца: наряды, голос, микрофон, характер и ИИ. Открывается клавишей K или /gem menu. */
public final class SettingsScreen extends Screen {
	public enum Tab { OUTFIT("Наряды"), VOICE("Голос"), MIC("Микрофон"), BRAIN("Характер и ИИ");
		final String title;

		Tab(String t) {
			title = t;
		}
	}

	private record Icon(int x, int y, String texture, boolean selected) {}

	private final Tab tab;
	private Accessories.Slot slot;
	private final List<Icon> icons = new ArrayList<>();
	private final List<String[]> labels = new ArrayList<>(); // {x, y, text}
	private int meterX = -1, meterY;

	public SettingsScreen(Tab tab) {
		this(tab, Accessories.Slot.HAT);
	}

	public SettingsScreen(Tab tab, Accessories.Slot slot) {
		super(Component.literal("Изумрудный питомец"));
		this.tab = tab;
		this.slot = slot;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	protected void init() {
		icons.clear();
		labels.clear();
		meterX = -1;
		int cx = this.width / 2;
		// Вкладки
		int tw = 100, tx = cx - (Tab.values().length * (tw + 4)) / 2;
		for (Tab t : Tab.values()) {
			String title = (t == tab ? "» " : "") + t.title + (t == tab ? " «" : "");
			addRenderableWidget(Button.builder(Component.literal(title), b -> open(t)).bounds(tx, 22, tw, 20).build());
			tx += tw + 4;
		}
		switch (tab) {
			case OUTFIT -> initOutfit(cx);
			case VOICE -> initVoice(cx);
			case MIC -> initMic(cx);
			case BRAIN -> initBrain(cx);
		}
		addRenderableWidget(Button.builder(Component.literal("Готово"), b -> onClose()).bounds(cx - 50, this.height - 28, 100, 20).build());
	}

	private void open(Tab t) {
		Minecraft.getInstance().gui.setScreen(new SettingsScreen(t, slot));
	}

	private void reopen() {
		Minecraft.getInstance().gui.setScreen(new SettingsScreen(tab, slot));
	}

	// ------------------------------------------------------------------ Наряды

	private void initOutfit(int cx) {
		PetConfig c = PetConfig.get();
		int y = 50;
		String[] names = {"Шапка", "В лапке", "На спине"};
		Accessories.Slot[] slots = Accessories.Slot.values();
		int sx = cx - 3 * 84 / 2;
		for (int i = 0; i < slots.length; i++) {
			Accessories.Slot s = slots[i];
			String cur = Accessories.label(Accessories.get(s));
			String title = (s == slot ? "» " : "") + names[i] + ": " + cur;
			addRenderableWidget(Button.builder(Component.literal(shorten(title, 13)), b -> {
				slot = s;
				reopen();
			}).tooltip(Tooltip.create(Component.literal(names[i] + ": " + cur))).bounds(sx + i * 84, y, 80, 20).build());
		}
		y += 28;

		// Сетка предметов выбранного слота
		Map<String, String> presets = Accessories.presets(slot);
		String current = Accessories.get(slot);
		int cols = 8, size = 22, gx = cx - cols * (size + 2) / 2;
		int i = 0;
		for (Map.Entry<String, String> e : presets.entrySet()) {
			String id = e.getValue();
			int bx = gx + (i % cols) * (size + 2), by = y + (i / cols) * (size + 2);
			boolean sel = id.equals(current);
			String icon = Accessories.ICONS.get(id);
			String text = icon == null ? Accessories.label(id).substring(0, 2) : "";
			addRenderableWidget(Button.builder(Component.literal(text), b -> {
				Accessories.set(slot, id);
				EmeraldBuddyClient.outfitFeedback(false);
				reopen();
			}).tooltip(Tooltip.create(Component.literal(Accessories.label(id)))).bounds(bx, by, size, size).build());
			icons.add(new Icon(bx + 3, by + 3, icon, sel));
			i++;
		}
		int rows = (presets.size() + cols - 1) / cols;
		y += rows * (size + 2) + 6;
		addRenderableWidget(Button.builder(Component.literal("Снять"), b -> {
			Accessories.set(slot, "");
			EmeraldBuddyClient.outfitFeedback(true);
			reopen();
		}).bounds(cx - 154, y, 100, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Предмет из руки"), b -> {
			var p = Minecraft.getInstance().player;
			if (p != null && !p.getMainHandItem().isEmpty()) {
				Accessories.set(slot, net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).toString());
				EmeraldBuddyClient.outfitFeedback(false);
			}
			reopen();
		}).tooltip(Tooltip.create(Component.literal("Возьми любой предмет в руку — он станет аксессуаром"))).bounds(cx - 50, y, 100, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Случайный образ"), b -> {
			Accessories.randomize();
			EmeraldBuddyClient.outfitFeedback(false);
			reopen();
		}).bounds(cx + 54, y, 100, 20).build());
		y += 26;
		addRenderableWidget(toggle("Блеск: ", c.glint, v -> c.glint = v, cx - 154, y, 150));
		List<String> trails = Accessories.TRAILS;
		int ti = Math.max(0, trails.indexOf(c.trail));
		addRenderableWidget(Button.builder(Component.literal("След: " + Accessories.TRAIL_LABELS.get(trails.get(ti))), b -> {
			c.trail = trails.get((ti + 1) % trails.size());
			PetConfig.save();
			EmeraldBuddyClient.outfitFeedback(false);
			reopen();
		}).bounds(cx + 4, y, 150, 20).build());
		y += 30;
		labels.add(new String[]{String.valueOf(cx), String.valueOf(y), "§7Нажми F5, чтобы увидеть питомца со стороны. Меню не ставит игру на паузу."});
	}

	// ------------------------------------------------------------------ Голос

	private void initVoice(int cx) {
		PetConfig c = PetConfig.get();
		int y = 54, x1 = cx - 154, x2 = cx + 4;
		addRenderableWidget(toggle("Говорить вслух: ", c.tts, v -> {
			c.tts = v;
			Tts.reset();
		}, x1, y, 150));
		String[] engines = {"piper", "windows"};
		String[] engineNames = {"Нейросеть Piper (живой)", "Системный Windows"};
		int ei = c.ttsEngine.equals("windows") ? 1 : 0;
		addRenderableWidget(Button.builder(Component.literal("Движок: " + engineNames[ei]), b -> {
			c.ttsEngine = engines[(ei + 1) % 2];
			PetConfig.save();
			Tts.reset();
			Tts.prepareAsync();
			reopen();
		}).tooltip(Tooltip.create(Component.literal("Piper — бесплатная нейросеть, звучит как живой человек. Скачается один раз (~85 МБ)."))).bounds(x2, y, 150, 20).build());
		y += 24;
		String[] voices = {"irina", "dmitri", "denis", "ruslan"};
		String[] voiceNames = {"Ирина (жен.)", "Дмитрий (муж.)", "Денис (муж.)", "Руслан (муж.)"};
		int vi = Math.max(0, java.util.Arrays.asList(voices).indexOf(c.ttsVoice));
		addRenderableWidget(Button.builder(Component.literal("Голос: " + voiceNames[vi]), b -> {
			c.ttsVoice = voices[(vi + 1) % voices.length];
			PetConfig.save();
			Tts.reset();
			Tts.prepareAsync();
			reopen();
		}).bounds(x1, y, 150, 20).build());
		addRenderableWidget(toggle("«Дзинь» перед фразой: ", c.ttsChime, v -> c.ttsChime = v, x2, y, 150));
		y += 24;
		stepper("Высота голоса", String.format(Locale.ROOT, "%.2f", c.ttsPitch), () -> c.ttsPitch = Math.max(0.8f, c.ttsPitch - 0.05f),
				() -> c.ttsPitch = Math.min(1.4f, c.ttsPitch + 0.05f), x1, y);
		stepper("Скорость", String.format(Locale.ROOT, "%.2f", c.ttsSpeed), () -> c.ttsSpeed = Math.max(0.6f, c.ttsSpeed - 0.1f),
				() -> c.ttsSpeed = Math.min(1.6f, c.ttsSpeed + 0.1f), x2, y);
		y += 24;
		stepper("Громкость", Math.round(c.ttsVolume * 100) + "%", () -> c.ttsVolume = Math.max(0.05f, c.ttsVolume - 0.1f),
				() -> c.ttsVolume = Math.min(1f, c.ttsVolume + 0.1f), x1, y);
		addRenderableWidget(Button.builder(Component.literal("▶ Проверить голос"), b -> {
			Tts.reset();
			Talker.say("Привет! Я " + c.name + ". Так звучит мой голос!");
		}).bounds(x2, y, 150, 20).build());
		y += 28;
		labels.add(new String[]{String.valueOf(cx), String.valueOf(y), "§7Статус: §f" + Tts.status()});
		labels.add(new String[]{String.valueOf(cx), String.valueOf(y + 12), "§7Звуки вместо голоса (если голос выключен): " + c.talkSounds});
	}

	// ------------------------------------------------------------------ Микрофон

	private void initMic(int cx) {
		PetConfig c = PetConfig.get();
		int y = 54, x1 = cx - 154, x2 = cx + 4;
		List<String> devices = new ArrayList<>();
		devices.add("");
		devices.addAll(AudioCapture.devices());
		int di = Math.max(0, devices.indexOf(c.micDevice));
		String devName = c.micDevice.isBlank() ? "по умолчанию" : c.micDevice;
		addRenderableWidget(Button.builder(Component.literal("Микрофон: " + shorten(devName, 26)), b -> {
			c.micDevice = devices.get((di + 1) % devices.size());
			PetConfig.save();
			SpeechInput.reset();
			reopen();
		}).tooltip(Tooltip.create(Component.literal("Нажимай, чтобы перебрать микрофоны. Сейчас: " + devName))).bounds(x1, y, 304, 20).build());
		y += 24;
		String[] modes = {"push", "toggle", "wake"};
		String[] modeNames = {"Держать клавишу", "Нажал — нажал", "Позвать по имени"};
		int mi = Math.max(0, java.util.Arrays.asList(modes).indexOf(c.micMode));
		addRenderableWidget(Button.builder(Component.literal("Режим: " + modeNames[mi]), b -> {
			c.micMode = modes[(mi + 1) % modes.length];
			PetConfig.save();
			reopen();
		}).tooltip(Tooltip.create(Component.literal("Держать клавишу V; нажать V, сказать, нажать V; или всегда слушать и откликаться на имя «" + c.name + "»")))
				.bounds(x1, y, 150, 20).build());
		stepper("Усиление", Math.round(c.micGain * 100) + "%", () -> c.micGain = Math.max(0.3f, c.micGain - 0.25f),
				() -> c.micGain = Math.min(6f, c.micGain + 0.25f), x2, y);
		y += 24;
		String[] engines = {"whisper", "vosk"};
		String[] engineNames = {"Whisper (точный)", "Vosk (быстрый)"};
		int ei = c.sttEngine.equals("vosk") ? 1 : 0;
		addRenderableWidget(Button.builder(Component.literal("Распознавание: " + engineNames[ei]), b -> {
			c.sttEngine = engines[(ei + 1) % 2];
			PetConfig.save();
			SpeechInput.reset();
			reopen();
		}).bounds(x1, y, 150, 20).build());
		String[] models = {"base", "small", "turbo"};
		String[] modelNames = {"быстрая (60 МБ)", "точная (190 МБ)", "лучшая (570 МБ)"};
		int wi = Math.max(0, java.util.Arrays.asList(models).indexOf(c.whisperModel));
		addRenderableWidget(Button.builder(Component.literal("Модель: " + modelNames[wi]), b -> {
			c.whisperModel = models[(wi + 1) % models.length];
			PetConfig.save();
			SpeechInput.reset();
			reopen();
		}).tooltip(Tooltip.create(Component.literal("Только для Whisper. «Лучшая» нужна мощному ПК, иначе ответ будет долгим."))).bounds(x2, y, 150, 20).build());
		y += 24;
		stepper("Порог (имя)", String.format(Locale.ROOT, "%.3f", c.micThreshold), () -> c.micThreshold = Math.max(0.003f, c.micThreshold - 0.005f),
				() -> c.micThreshold = Math.min(0.2f, c.micThreshold + 0.005f), x1, y);
		addRenderableWidget(Button.builder(Component.literal("🎤 Тест микрофона"), b -> SpeechInput.test())
				.tooltip(Tooltip.create(Component.literal("Скажи что-нибудь 4 секунды: покажу громкость, проиграю запись и скажу, что расслышал")))
				.bounds(x2, y, 150, 20).build());
		y += 28;
		meterX = x1;
		meterY = y;
		y += 18;
		labels.add(new String[]{String.valueOf(cx), String.valueOf(y), "§7Распознавание: §f" + SpeechInput.state() + (SpeechInput.status().isEmpty() ? "" : " — " + SpeechInput.status())});
		labels.add(new String[]{String.valueOf(cx), String.valueOf(y + 12), "§7В режиме «по имени» полоса должна быть выше порога, когда говоришь, и ниже — в тишине."});
	}

	// ------------------------------------------------------------------ Характер и ИИ

	private void initBrain(int cx) {
		PetConfig c = PetConfig.get();
		int y = 50, x1 = cx - 154, x2 = cx + 4;
		Personality[] ps = Personality.values();
		int pi = c.personality().ordinal();
		addRenderableWidget(Button.builder(Component.literal("Характер: " + c.personality().title), b -> {
			Personality next = ps[(pi + 1) % ps.length];
			if (next == Personality.CUSTOM && c.customPersonality.isBlank()) next = ps[(pi + 2) % ps.length];
			c.personality = next.id;
			PetConfig.save();
			Brain.clearHistory();
			reopen();
		}).tooltip(Tooltip.create(Component.literal("Свой характер: /gem personality custom <описание>"))).bounds(x1, y, 150, 20).build());
		String[] chat = {"Молчун", "Обычно", "Болтун"};
		addRenderableWidget(Button.builder(Component.literal("Болтливость: " + chat[Math.max(0, Math.min(2, c.chattiness))]), b -> {
			c.chattiness = (c.chattiness + 1) % 3;
			PetConfig.save();
			reopen();
		}).bounds(x2, y, 150, 20).build());
		y += 24;
		addRenderableWidget(toggle("Сам заводит разговор: ", c.startConversations, v -> c.startConversations = v, x1, y, 150));
		addRenderableWidget(toggle("Реакции на события: ", c.events, v -> c.events = v, x2, y, 150));
		y += 24;
		addRenderableWidget(toggle("Замечает игроков: ", c.watchPlayers, v -> c.watchPlayers = v, x1, y, 150));
		addRenderableWidget(toggle("Слышит игроков (SVC): ", c.hearOthers, v -> c.hearOthers = v, x2, y, 150));
		y += 24;
		addRenderableWidget(toggle("Характер меняется сам: ", c.evolvingPersonality, v -> c.evolvingPersonality = v, x1, y, 150));
		addRenderableWidget(toggle("Повтор реплик в чат: ", c.chatLog, v -> c.chatLog = v, x2, y, 150));
		y += 24;
		String[] aiModes = {"auto", "deepseek", "off", "manual"};
		String[] aiNames = {"Авто", "DeepSeek", "Выкл", "Свой сервер"};
		int ai = Math.max(0, java.util.Arrays.asList(aiModes).indexOf(c.aiMode));
		addRenderableWidget(Button.builder(Component.literal("ИИ: " + aiNames[ai]), b -> {
			c.aiMode = aiModes[(ai + 1) % aiModes.length];
			PetConfig.save();
			AiConnector.reconnect();
			reopen();
		}).tooltip(Tooltip.create(Component.literal("Авто: DeepSeek (если введён ключ) → Ollama → LM Studio → бесплатный онлайн. Ключ DeepSeek: /gem ai deepseek key <ключ>"))).bounds(x1, y, 150, 20).build());
		addRenderableWidget(toggle("Онлайн-ИИ разрешён: ", c.aiAllowOnline, v -> {
			c.aiAllowOnline = v;
			AiConnector.reconnect();
		}, x2, y, 150));
		y += 24;
		addRenderableWidget(Button.builder(Component.literal("Забыть мои просьбы"), b -> {
			c.traits.clear();
			PetConfig.save();
			Brain.clearHistory();
			reopen();
		}).tooltip(Tooltip.create(Component.literal("Сейчас: " + (c.traits.isEmpty() ? "нет" : String.join("; ", c.traits))))).bounds(x1, y, 150, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Забыть факты обо мне"), b -> {
			c.facts.clear();
			c.playerNickname = "";
			PetConfig.save();
			Brain.clearHistory();
			reopen();
		}).tooltip(Tooltip.create(Component.literal("Сейчас: " + (c.facts.isEmpty() ? "нет" : String.join("; ", c.facts))))).bounds(x2, y, 150, 20).build());
		y += 28;
		labels.add(new String[]{String.valueOf(cx), String.valueOf(y), "§7ИИ: §f" + AiConnector.statusText()});
		labels.add(new String[]{String.valueOf(cx), String.valueOf(y + 12), "§7Настроение: §f" + Mood.describe() + (c.playerNickname.isBlank() ? "" : "§7 · зовёт тебя §f" + c.playerNickname)});
	}

	// ------------------------------------------------------------------ помощники

	private Button toggle(String label, boolean value, Consumer<Boolean> set, int x, int y, int w) {
		return Button.builder(Component.literal(label + (value ? "§aвкл" : "§cвыкл")), b -> {
			set.accept(!value);
			PetConfig.save();
			reopen();
		}).bounds(x, y, w, 20).build();
	}

	private void stepper(String label, String value, Runnable minus, Runnable plus, int x, int y) {
		addRenderableWidget(Button.builder(Component.literal("−"), b -> {
			minus.run();
			PetConfig.save();
			reopen();
		}).bounds(x, y, 20, 20).build());
		addRenderableWidget(Button.builder(Component.literal(label + ": " + value), b -> {}).bounds(x + 22, y, 106, 20).build());
		addRenderableWidget(Button.builder(Component.literal("+"), b -> {
			plus.run();
			PetConfig.save();
			reopen();
		}).bounds(x + 130, y, 20, 20).build());
	}

	private static String shorten(String s, int max) {
		return s.length() <= max ? s : s.substring(0, max - 1) + "…";
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		super.extractRenderState(g, mouseX, mouseY, delta);
		g.centeredText(this.font, "◆ " + PetConfig.get().name + " — " + tab.title, this.width / 2, 8, 0xFF7CFFA0);
		for (Icon ic : icons) {
			if (ic.selected) g.fill(ic.x - 3, ic.y - 3, ic.x + 19, ic.y + 19, 0x8055FF55);
			if (ic.texture != null) {
				g.blit(RenderPipelines.GUI_TEXTURED, Identifier.withDefaultNamespace("textures/" + ic.texture + ".png"), ic.x, ic.y, 0f, 0f, 16, 16, 16, 16);
			}
		}
		for (String[] l : labels) {
			g.centeredText(this.font, l[2], Integer.parseInt(l[0]), Integer.parseInt(l[1]), 0xFFFFFFFF);
		}
		if (meterX >= 0) {
			// Индикатор громкости микрофона (во время теста или при режиме «по имени»).
			int w = 304;
			float lvl = Math.min(1f, SpeechInput.level() * 5f);
			float thr = Math.min(1f, PetConfig.get().micThreshold * 5f);
			g.fill(meterX, meterY, meterX + w, meterY + 10, 0xFF202020);
			int col = lvl > 0.9f ? 0xFFFF5555 : lvl > thr ? 0xFF55FF55 : 0xFF888888;
			g.fill(meterX, meterY, meterX + (int) (w * lvl), meterY + 10, col);
			g.fill(meterX + (int) (w * thr), meterY - 2, meterX + (int) (w * thr) + 1, meterY + 12, 0xFFFFFF55);
		}
	}
}
