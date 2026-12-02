package ru.pechenkanow.emeraldbuddy;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;

import java.util.ArrayList;
import java.util.List;

/**
 * Мордочка на изумруде: глаза и рот из маленьких «пикселей», меняются от эмоции.
 * Координаты — в единицах модели предмета (спрайт от -0.5 до 0.5).
 */
public final class PetFace {
	private static final int DARK = 0xFF16301F;
	private static final int PINK = 0xFFFF5FA2;
	private static final int BLUSH = 0x90FF7FA0;
	private static final int TEAR = 0xFF59B4FF;
	private static final int WHITE = 0xFFEFFFF4;
	/** Толщина плоского спрайта предмета — 1/16, рисуем чуть поверх обеих сторон. */
	private static final float Z = 0.0335f;

	private record Box(float x1, float y1, float x2, float y2, int color) {}

	private PetFace() {}

	public static void draw(PoseStack ps, SubmitNodeCollector out, Emotion.Kind kind, boolean blink, float time) {
		List<Box> boxes = new ArrayList<>();
		build(boxes, kind, blink, time);
		out.submitCustomGeometry(ps, RenderTypes.debugFilledBox(), (pose, buf) -> {
			// Мордочка только с одной стороны — спереди (куда смотрит питомец).
			float side = PetConfig.get().faceFront ? Z : -Z;
			for (Box b : boxes) quad(pose, buf, side < 0 ? mirror(b) : b, side);
		});
	}

	private static void build(List<Box> b, Emotion.Kind k, boolean blink, float time) {
		float ex = 0.1f, ey = 0.05f;
		// --- Глаза ---
		boolean closed = blink || k == Emotion.Kind.SLEEPY;
		switch (k) {
			case HAPPY, PROUD -> {
				caret(b, -ex, ey);
				caret(b, ex, ey);
			}
			case LOVE -> {
				heart(b, -ex, ey);
				heart(b, ex, ey);
			}
			case SURPRISED -> {
				eye(b, -ex, ey, 0.085f, 0.1f, closed);
				eye(b, ex, ey, 0.085f, 0.1f, closed);
			}
			case SCARED -> {
				eye(b, -ex, ey, 0.04f, 0.045f, closed);
				eye(b, ex, ey, 0.04f, 0.045f, closed);
			}
			case THINKING -> {
				eye(b, -ex + 0.02f, ey + 0.03f, 0.055f, 0.07f, closed);
				eye(b, ex + 0.02f, ey + 0.03f, 0.055f, 0.07f, closed);
			}
			case SAD -> {
				eye(b, -ex, ey - 0.01f, 0.055f, 0.07f, closed);
				eye(b, ex, ey - 0.01f, 0.055f, 0.07f, closed);
				// грустные бровки домиком
				b.add(new Box(-ex - 0.04f, ey + 0.07f, -ex, ey + 0.085f, DARK));
				b.add(new Box(-ex, ey + 0.085f, -ex + 0.03f, ey + 0.1f, DARK));
				b.add(new Box(ex, ey + 0.07f, ex + 0.04f, ey + 0.085f, DARK));
				b.add(new Box(ex - 0.03f, ey + 0.085f, ex, ey + 0.1f, DARK));
				// слезинка стекает
				float ty = ey - 0.06f - (time % 40) / 40f * 0.14f;
				b.add(new Box(-ex - 0.015f, ty, -ex + 0.015f, ty + 0.03f, TEAR));
			}
			case ANGRY -> {
				eye(b, -ex, ey, 0.06f, 0.06f, closed);
				eye(b, ex, ey, 0.06f, 0.06f, closed);
				// сердитые брови: внутренний край ниже
				b.add(new Box(-ex - 0.05f, ey + 0.08f, -ex - 0.01f, ey + 0.1f, DARK));
				b.add(new Box(-ex - 0.01f, ey + 0.06f, -ex + 0.04f, ey + 0.08f, DARK));
				b.add(new Box(ex + 0.01f, ey + 0.08f, ex + 0.05f, ey + 0.1f, DARK));
				b.add(new Box(ex - 0.04f, ey + 0.06f, ex + 0.01f, ey + 0.08f, DARK));
			}
			default -> {
				eye(b, -ex, ey, 0.06f, 0.08f, closed);
				eye(b, ex, ey, 0.06f, 0.08f, closed);
			}
		}

		// --- Рот ---
		float my = -0.09f;
		switch (k) {
			case HAPPY, PROUD, LOVE -> smile(b, my);
			case SAD -> frown(b, my);
			case SURPRISED -> b.add(new Box(-0.03f, my - 0.03f, 0.03f, my + 0.03f, DARK));
			case ANGRY -> b.add(new Box(-0.05f, my - 0.005f, 0.05f, my + 0.015f, DARK));
			case SCARED -> { // дрожащий рот-зигзаг
				for (int i = 0; i < 5; i++) {
					float x = -0.06f + i * 0.025f;
					float y = my + (i % 2 == 0 ? 0f : 0.015f);
					b.add(new Box(x, y, x + 0.025f, y + 0.015f, DARK));
				}
			}
			case SLEEPY -> b.add(new Box(-0.015f, my - 0.01f, 0.015f, my + 0.02f, DARK));
			case THINKING -> b.add(new Box(0.0f, my, 0.05f, my + 0.015f, DARK));
			default -> b.add(new Box(-0.03f, my, 0.03f, my + 0.015f, DARK));
		}

		// --- Румянец ---
		if (k == Emotion.Kind.LOVE || k == Emotion.Kind.HAPPY) {
			b.add(new Box(-0.2f, -0.04f, -0.14f, -0.015f, BLUSH));
			b.add(new Box(0.14f, -0.04f, 0.2f, -0.015f, BLUSH));
		}
	}

	private static void eye(List<Box> b, float cx, float cy, float w, float h, boolean closed) {
		if (closed) {
			b.add(new Box(cx - w / 2 - 0.005f, cy - 0.008f, cx + w / 2 + 0.005f, cy + 0.008f, DARK));
			return;
		}
		b.add(new Box(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2, DARK));
		// блик
		b.add(new Box(cx - w / 2 + 0.008f, cy + h / 2 - 0.025f, cx - w / 2 + 0.024f, cy + h / 2 - 0.009f, WHITE));
	}

	/** Глаз «^» — радость. */
	private static void caret(List<Box> b, float cx, float cy) {
		b.add(new Box(cx - 0.045f, cy - 0.01f, cx - 0.015f, cy + 0.012f, DARK));
		b.add(new Box(cx - 0.015f, cy + 0.012f, cx + 0.015f, cy + 0.034f, DARK));
		b.add(new Box(cx + 0.015f, cy - 0.01f, cx + 0.045f, cy + 0.012f, DARK));
	}

	private static void heart(List<Box> b, float cx, float cy) {
		b.add(new Box(cx - 0.04f, cy, cx - 0.005f, cy + 0.03f, PINK));
		b.add(new Box(cx + 0.005f, cy, cx + 0.04f, cy + 0.03f, PINK));
		b.add(new Box(cx - 0.03f, cy - 0.02f, cx + 0.03f, cy + 0.005f, PINK));
		b.add(new Box(cx - 0.012f, cy - 0.035f, cx + 0.012f, cy - 0.015f, PINK));
	}

	private static void smile(List<Box> b, float my) {
		b.add(new Box(-0.04f, my - 0.02f, 0.04f, my, DARK));
		b.add(new Box(-0.07f, my, -0.04f, my + 0.025f, DARK));
		b.add(new Box(0.04f, my, 0.07f, my + 0.025f, DARK));
	}

	private static void frown(List<Box> b, float my) {
		b.add(new Box(-0.04f, my + 0.005f, 0.04f, my + 0.025f, DARK));
		b.add(new Box(-0.07f, my - 0.02f, -0.04f, my + 0.005f, DARK));
		b.add(new Box(0.04f, my - 0.02f, 0.07f, my + 0.005f, DARK));
	}

	/** Зеркально по X — чтобы с обратной стороны лицо не было «наоборот». */
	private static Box mirror(Box b) {
		return new Box(-b.x2(), b.y1(), -b.x1(), b.y2(), b.color());
	}

	private static void quad(PoseStack.Pose pose, VertexConsumer buf, Box b, float z) {
		// Тонкий «кубик» вместо одного квадрата: так он виден независимо от отсечения граней.
		float z1 = z, z2 = z + Math.signum(z) * 0.003f;
		float x1 = b.x1(), x2 = b.x2(), y1 = b.y1(), y2 = b.y2();
		int c = b.color();
		// ближняя и дальняя грань
		buf.addVertex(pose, x1, y1, z1).setColor(c);
		buf.addVertex(pose, x2, y1, z1).setColor(c);
		buf.addVertex(pose, x2, y2, z1).setColor(c);
		buf.addVertex(pose, x1, y2, z1).setColor(c);
		buf.addVertex(pose, x2, y1, z2).setColor(c);
		buf.addVertex(pose, x1, y1, z2).setColor(c);
		buf.addVertex(pose, x1, y2, z2).setColor(c);
		buf.addVertex(pose, x2, y2, z2).setColor(c);
	}
}
