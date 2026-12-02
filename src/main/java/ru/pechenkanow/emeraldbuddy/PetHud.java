package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/** Реплики питомца над хотбаром + статус микрофона. */
public final class PetHud {
	private static final Identifier EMERALD_TEX = Identifier.withDefaultNamespace("textures/item/emerald.png");
	private PetHud() {}

	public static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return; // при F1 весь HUD и так скрыт
		Font font = mc.font;
		int cx = g.guiWidth() / 2;
		int baseY = g.guiHeight() - 72; // чуть выше места для actionbar-сообщений

		PetConfig cfg = PetConfig.get();
		EmeraldPet pet = EmeraldBuddyClient.pet();

		// --- Микрофон / загрузки ---
		SpeechInput.State vs = SpeechInput.state();
		if (vs == SpeechInput.State.LISTENING || vs == SpeechInput.State.TESTING) {
			int bars = Math.min(10, (int) (SpeechInput.level() * 60));
			String meter = "▮".repeat(bars) + "▯".repeat(10 - bars);
			drawBox(g, font, List.of((vs == SpeechInput.State.TESTING ? "● Тест микрофона " : "● Слушаю ") + meter), cx, baseY - 14, 0xFFFF5555, 1f);
		} else if (vs == SpeechInput.State.PROCESSING) {
			drawBox(g, font, List.of("◆ Распознаю..."), cx, baseY - 14, 0xFFAAAAAA, 1f);
		} else if (vs == SpeechInput.State.PREPARING) {
			drawBox(g, font, List.of("◆ Уши: " + SpeechInput.status()), cx, baseY - 14, 0xFFAAAAAA, 1f);
		} else if (!Tts.downloadStatus().isEmpty()) {
			drawBox(g, font, List.of("◆ Голос: " + Tts.downloadStatus()), cx, baseY - 14, 0xFFAAAAAA, 1f);
		}

		// --- Реплика ---
		String text = Talker.current();
		if (text != null && !text.isEmpty()) {
			List<String> lines = wrap(font, "◆ " + cfg.name + ": " + text, 260);
			int y = baseY - 28 - (lines.size() - 1) * 10;
			drawBox(g, font, lines, cx, y, 0xFF7CFFA0, Talker.alpha());
		}

		// --- Выглядывает из кармана (вид от первого лица) ---
		if (pet != null && pet.mode == EmeraldPet.Mode.POCKET && mc.options.getCameraType().isFirstPerson()) {
			drawPeek(g, pet, delta.getGameTimeDeltaPartialTick(true));
		}
	}

	/** Изумрудик высовывается из-за краёв экрана и прячется обратно. */
	private static void drawPeek(GuiGraphicsExtractor g, EmeraldPet pet, float pt) {
		float a = pet.peekAmount(pt);
		if (a <= 0.01f) return;
		int w = g.guiWidth(), h = g.guiHeight();
		float time = pet.age + pt;
		float size = 32f;
		float x, y, rot;
		switch (pet.peekSpot % 4) {
			case 0 -> { // снизу слева
				x = 40;
				y = h + size * 0.5f - a * size * 0.9f;
				rot = 0.15f;
			}
			case 1 -> { // снизу справа (за хотбаром)
				x = w - 40;
				y = h + size * 0.5f - a * size * 0.9f;
				rot = -0.15f;
			}
			case 2 -> { // слева посередине
				x = -size * 0.5f + a * size * 0.8f;
				y = h * 0.45f;
				rot = 0.9f;
			}
			default -> { // справа посередине
				x = w + size * 0.5f - a * size * 0.8f;
				y = h * 0.45f;
				rot = -0.9f;
			}
		}
		rot += Mth.sin(time * 0.25f) * 0.12f; // оглядывается
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().rotate(rot);
		g.pose().scale(size / 16f);
		g.blit(RenderPipelines.GUI_TEXTURED, EMERALD_TEX, -8, -8, 0f, 0f, 16, 16, 16, 16);
		g.pose().popMatrix();
	}

	private static void drawBox(GuiGraphicsExtractor g, Font font, List<String> lines, int cx, int y, int color, float alpha) {
		int w = 0;
		for (String l : lines) w = Math.max(w, font.width(l));
		int a = Math.max(8, (int) (alpha * 255));
		int bg = ((int) (alpha * 0x90) << 24);
		g.fill(cx - w / 2 - 4, y - 3, cx + w / 2 + 4, y + lines.size() * 10 + 1, bg);
		int col = (a << 24) | (color & 0x00FFFFFF);
		for (int i = 0; i < lines.size(); i++) {
			g.centeredText(font, lines.get(i), cx, y + i * 10, col);
		}
	}

	private static List<String> wrap(Font font, String text, int maxWidth) {
		List<String> out = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			String test = line.isEmpty() ? word : line + " " + word;
			if (font.width(test) > maxWidth && !line.isEmpty()) {
				out.add(line.toString());
				line = new StringBuilder(word);
			} else {
				line = new StringBuilder(test);
			}
		}
		if (!line.isEmpty()) out.add(line.toString());
		return out;
	}
}
