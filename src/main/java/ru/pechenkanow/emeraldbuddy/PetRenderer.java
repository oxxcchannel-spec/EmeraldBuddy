package ru.pechenkanow.emeraldbuddy;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/**
 * Рисует питомца как 3D-модель предмета «Изумруд» + аксессуары.
 *
 * Система координат «тела»: +Z — куда смотрит питомец, +Y — вверх, +X — его левый бок.
 */
public final class PetRenderer {
	private static final float SCALE = 0.55f;
	private static final float PI = (float) Math.PI;
	private static final ItemStack EMERALD = new ItemStack(Items.EMERALD);
	private static final ItemStack EMERALD_GLINT = Util.glint(new ItemStack(Items.EMERALD));
	private static final ItemStackRenderState STATE = new ItemStackRenderState();

	private PetRenderer() {}

	public static void render(LevelRenderContext ctx) {
		Minecraft mc = Minecraft.getInstance();
		EmeraldPet pet = EmeraldBuddyClient.pet();
		ClientLevel level = mc.level;
		LocalPlayer player = mc.player;
		if (pet == null || level == null || player == null) return;

		float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Vec3 cam = ctx.levelState().cameraRenderState.pos;
		PoseStack ps = ctx.poseStack();
		SubmitNodeCollector out = ctx.submitNodeCollector();
		boolean firstPerson = mc.options.getCameraType().isFirstPerson() && mc.getCameraEntity() == player;

		if (pet.mode == EmeraldPet.Mode.POCKET) {
			if (!firstPerson) renderPocketPeek(mc, pet, player, ps, out, cam, pt);
		} else if (pet.onShoulder()) {
			if (!firstPerson) renderShoulder(mc, pet, player, ps, out, cam, pt);
		} else {
			renderInWorld(mc, pet, ps, out, cam, pt);
		}
	}

	// ------------------------------------------------------------------ на земле / в воде

	private static void renderInWorld(Minecraft mc, EmeraldPet pet, PoseStack ps, SubmitNodeCollector out, Vec3 cam, float pt) {
		Vec3 at = pet.lerpPos(pt);
		float facing = pet.lerpFacing(pt);
		float roll = pet.lerpRoll(pt);
		float blend = pet.lerpRollBlend(pt);
		float time = pet.age + pt;
		int light = light(mc.level, at);

		ps.pushPose();
		if (pet.inFluid) {
			// Лежит плашмя и покачивается на волнах, как бревно.
			ps.translate(at.x - cam.x, at.y - cam.y + 0.04 + Mth.sin(time * 0.1f) * 0.02, at.z - cam.z);
			ps.mulPose(new Quaternionf().rotationY(facing));
			ps.mulPose(new Quaternionf().rotationX(PI / 2f + Mth.sin(time * 0.13f) * 0.08f));
			drawGem(mc, ps, out, light);
			ps.popPose();
			return;
		}

		float sleep = pet.sleepAmount(pt);
		double centerY = EmeraldPet.ROLL_RADIUS + 0.02 + Math.abs(Mth.sin(roll * 2)) * 0.025 * blend;
		centerY -= sleep * (EmeraldPet.ROLL_RADIUS - 0.06);
		ps.translate(at.x - cam.x, at.y - cam.y + centerY, at.z - cam.z);
		applyEmotion(pet, ps, time);

		// --- Анимации скуки ---
		float animYaw = 0, tiltZ = 0, tiltX = 0, sx = 1, sy = 1;
		if (pet.idle != EmeraldPet.Idle.NONE && pet.idle != EmeraldPet.Idle.SLEEP) {
			float p = Mth.clamp((pet.idleTicks + pt) / Math.max(1, pet.idleLength), 0, 1);
			switch (pet.idle) {
				case SPIN -> animYaw = easeInOut(p) * PI * 2;
				case WOBBLE -> tiltZ = Mth.sin(p * PI * 6) * 0.35f * (1 - p);
				case LOOK -> animYaw = Mth.sin(p * PI * 2) * 1.1f;
				case STRETCH -> {
					float k = Mth.sin(p * PI);
					sy = 1 + 0.25f * k;
					sx = 1 - 0.12f * k;
				}
				case HOP -> {
					float k = Mth.sin(p * PI);
					sy = 1 + 0.15f * k;
					sx = 1 - 0.08f * k;
				}
				default -> {}
			}
		}
		tiltX = -sleep * 1.35f; // засыпая, ложится на спинку
		if (pet.patTicks > 0) { // сплющивается от поглаживания
			float k = Mth.sin((10 - pet.patTicks + pt) / 10f * PI);
			sy *= 1 - 0.22f * k;
			sx *= 1 + 0.15f * k;
		}

		ps.mulPose(new Quaternionf().rotationY(facing + animYaw));
		ps.mulPose(new Quaternionf().rotationZ(tiltZ));
		ps.mulPose(new Quaternionf().rotationX(tiltX));
		// Припал к земле перед прыжком за опытом — сплющен и наклонён вперёд.
		float cr = Mth.lerp(pt, pet.prevCrouch, pet.crouch);
		if (cr > 0.01f) {
			sy *= 1 - 0.3f * cr;
			sx *= 1 + 0.15f * cr;
			ps.translate(Mth.sin(time * 1.7f) * 0.01f * cr, -0.05 * cr, 0); // виляет «попой»
		}
		ps.mulPose(new Quaternionf().rotationX(0.35f * cr));
		ps.scale(sx, sy, sx);

		// Сам изумруд: катится боком, как колесо (blend=1), или стоит лицом (blend=0).
		ps.pushPose();
		ps.mulPose(new Quaternionf().rotationY(-blend * PI / 2f));
		ps.mulPose(new Quaternionf().rotationZ(-roll));
		drawGem(mc, ps, out, light);
		ps.popPose();

		drawAccessories(mc, ps, out, light, time, 1f);
		ps.popPose();
	}

	// ------------------------------------------------------------------ на плече

	private static void renderShoulder(Minecraft mc, EmeraldPet pet, LocalPlayer player, PoseStack ps, SubmitNodeCollector out, Vec3 cam, float pt) {
		if (player.isFallFlying() || pet.flying) {
			renderFlight(mc, pet, player, ps, out, cam, pt);
			return;
		}
		Vec3 pp = player.getPosition(pt);
		float body = Mth.rotLerp(pt, player.yBodyRotO, player.yBodyRot) * Mth.DEG_TO_RAD;
		float time = pet.age + pt;
		// Высота плеча — от реальной высоты глаз (учитывает плавание, лодку, присед, ползание).
		double up = player.getEyeHeight() - 0.05;
		double side = player.isSwimming() || player.isVisuallyCrawling() ? 0.25 : 0.38;
		// Левое плечо: при yaw=0 игрок смотрит на +Z, его лево = +X.
		Vec3 at = pp.add(Math.cos(body) * side, up, Math.sin(body) * side);
		int light = light(mc.level, at);

		ps.pushPose();
		ps.translate(at.x - cam.x, at.y - cam.y, at.z - cam.z);
		applyEmotion(pet, ps, time);
		ps.mulPose(new Quaternionf().rotationY(-body));
		ps.mulPose(new Quaternionf().rotationZ(Mth.sin(time * 0.15f) * 0.08f));
		if (pet.patTicks > 0) {
			float k = Mth.sin((10 - pet.patTicks + pt) / 10f * PI);
			ps.scale(1 + 0.15f * k, 1 - 0.2f * k, 1 + 0.15f * k);
		}
		ps.scale(0.8f, 0.8f, 0.8f);
		drawGem(mc, ps, out, light);
		drawAccessories(mc, ps, out, light, time, 1f);
		ps.popPose();
	}

	// ------------------------------------------------------------------ полёт на элитрах

	/**
	 * Во время полёта игрок лежит горизонтально — питомец сидит у него на спине,
	 * смотрит по направлению полёта и чуть вниз, чтобы видеть постройки.
	 */
	private static void renderFlight(Minecraft mc, EmeraldPet pet, LocalPlayer player, PoseStack ps, SubmitNodeCollector out, Vec3 cam, float pt) {
		Vec3 pp = player.getPosition(pt);
		Vec3 look = player.getViewVector(pt);
		float time = pet.age + pt;
		// Спина: чуть выше центра тела и немного назад от головы.
		Vec3 at = pp.add(-look.x * 0.15, 0.62 + Math.max(0, -look.y) * 0.15, -look.z * 0.15);
		int light = light(mc.level, at);
		float yaw = (float) Math.atan2(look.x, look.z);
		// Смотрит вниз сильнее, когда заметил постройку.
		float down = 0.35f + (Surroundings.lookingAtBuild() ? 0.45f : 0f);

		ps.pushPose();
		ps.translate(at.x - cam.x, at.y - cam.y, at.z - cam.z);
		applyEmotion(pet, ps, time);
		ps.mulPose(new Quaternionf().rotationY(yaw));
		ps.mulPose(new Quaternionf().rotationX(down));
		// Ветер треплет.
		ps.mulPose(new Quaternionf().rotationZ(Mth.sin(time * 0.9f) * 0.05f));
		ps.scale(0.8f, 0.8f, 0.8f);
		drawGem(mc, ps, out, light);
		drawAccessories(mc, ps, out, light, time, 1f);
		ps.popPose();
	}

	// ------------------------------------------------------------------ выглядывает из кармана

	/** Места на теле игрока (в его системе: +X — лево, +Z — вперёд). */
	private static final double[][] POCKETS = {
			{-0.3, 0.72, 0.05},  // правый карман штанов
			{0.3, 0.72, 0.05},   // левый карман
			{0.0, 1.25, -0.22},  // из-за спины
			{0.14, 1.28, 0.17},  // нагрудный карман
	};

	private static void renderPocketPeek(Minecraft mc, EmeraldPet pet, LocalPlayer player, PoseStack ps, SubmitNodeCollector out, Vec3 cam, float pt) {
		float amount = pet.peekAmount(pt);
		if (amount <= 0.01f) return;
		Vec3 pp = player.getPosition(pt);
		float body = Mth.rotLerp(pt, player.yBodyRotO, player.yBodyRot) * Mth.DEG_TO_RAD;
		double[] spot = POCKETS[pet.peekSpot % POCKETS.length];
		double scaleY = player.getEyeHeight() / 1.62;
		// Перевод из системы игрока в мир.
		double lx = spot[0], lz = spot[2];
		double wx = lx * Math.cos(body) - lz * Math.sin(body);
		double wz = lx * Math.sin(body) + lz * Math.cos(body);
		Vec3 at = pp.add(wx, spot[1] * scaleY + amount * 0.12 - 0.08, wz);
		float time = pet.age + pt;

		ps.pushPose();
		ps.translate(at.x - cam.x, at.y - cam.y, at.z - cam.z);
		float outward = pet.peekSpot == 2 ? PI : 0; // из-за спины смотрит назад-вбок
		ps.mulPose(new Quaternionf().rotationY(-body + outward + Mth.sin(time * 0.2f) * 0.5f));
		ps.mulPose(new Quaternionf().rotationZ(Mth.sin(time * 0.3f) * 0.15f));
		float s = 0.45f * amount;
		ps.scale(s, s, s);
		drawGem(mc, ps, out, light(mc.level, at));
		ps.popPose();
	}

	// ------------------------------------------------------------------ части

	private static void drawGem(Minecraft mc, PoseStack ps, SubmitNodeCollector out, int light) {
		drawGem(mc, ps, out, light, true);
	}

	private static void drawGem(Minecraft mc, PoseStack ps, SubmitNodeCollector out, int light, boolean face) {
		ps.pushPose();
		ps.scale(SCALE, SCALE, SCALE);
		ItemStack gem = PetConfig.get().glint ? EMERALD_GLINT : EMERALD;
		mc.getItemModelResolver().updateForTopItem(STATE, gem, ItemDisplayContext.FIXED, mc.level, null, 0);
		STATE.submit(ps, out, light, OverlayTexture.NO_OVERLAY, 0);
		if (face) PetFace.draw(ps, out, Emotion.current(), Emotion.blinking(), Emotion.age());
		ps.popPose();
	}

	/** Аксессуары в системе «тела» (центр изумруда в начале координат). */
	private static void drawAccessories(Minecraft mc, PoseStack ps, SubmitNodeCollector out, int light, float time, float k) {
		ItemStack hat = Accessories.stack(Accessories.Slot.HAT);
		if (!hat.isEmpty()) {
			ps.pushPose();
			ps.translate(0, EmeraldPet.ROLL_RADIUS + 0.06, 0);
			ps.scale(0.3f * k, 0.3f * k, 0.3f * k);
			drawItem(mc, ps, out, hat, light);
			ps.popPose();
		}
		ItemStack hold = Accessories.stack(Accessories.Slot.HOLD);
		if (!hold.isEmpty()) {
			ps.pushPose();
			ps.translate(-0.2, -0.02 + Mth.sin(time * 0.12f) * 0.015, 0.05); // правый бок
			ps.mulPose(new Quaternionf().rotationZ(-0.6f));
			ps.scale(0.28f * k, 0.28f * k, 0.28f * k);
			drawItem(mc, ps, out, hold, light);
			ps.popPose();
		}
		ItemStack back = Accessories.stack(Accessories.Slot.BACK);
		if (!back.isEmpty()) {
			ps.pushPose();
			ps.translate(0, 0.0, -0.1);
			ps.mulPose(new Quaternionf().rotationY(PI));
			ps.scale(0.3f * k, 0.3f * k, 0.3f * k);
			drawItem(mc, ps, out, back, light);
			ps.popPose();
		}
	}

	private static void drawItem(Minecraft mc, PoseStack ps, SubmitNodeCollector out, ItemStack stack, int light) {
		mc.getItemModelResolver().updateForTopItem(STATE, stack, ItemDisplayContext.FIXED, mc.level, null, 0);
		STATE.submit(ps, out, light, OverlayTexture.NO_OVERLAY, 0);
	}

	private static int light(ClientLevel level, Vec3 at) {
		BlockPos bp = BlockPos.containing(at);
		int block = Math.max(level.getBrightness(LightLayer.BLOCK, bp), Mood.glow()); // светится сам, сильнее когда счастлив
		int sky = level.getBrightness(LightLayer.SKY, bp);
		return (block << 4) | (sky << 20);
	}

	/** Дрожь (страх высоты) и икота. */
	private static void applyEmotion(EmeraldPet pet, PoseStack ps, float time) {
		if (pet.shiverTicks > 0) {
			ps.translate(Mth.sin(time * 3.1f) * 0.012, 0, Mth.cos(time * 2.7f) * 0.012);
		}
		if (pet.hiccupTicks > 0) {
			// Каждые 30 тиков — «ик!» и подскок.
			float phase = (pet.hiccupTicks % 30);
			if (phase > 24) ps.translate(0, Mth.sin((30 - phase) / 6f * PI) * 0.08, 0);
		}
	}

	private static float easeInOut(float t) {
		return t * t * (3 - 2 * t);
	}

	private static final class Util {
		static ItemStack glint(ItemStack s) {
			s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
			return s;
		}
	}
}
