package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Клиентский питомец. Это НЕ сущность сервера: своя простая физика,
 * поэтому мод работает на любом сервере и его видишь только ты.
 */
public final class EmeraldPet {
	public enum Mode { FOLLOW, STAY, SHOULDER, POCKET }

	/** Анимации скуки. */
	public enum Idle { NONE, SPIN, WOBBLE, HOP, LOOK, STRETCH, SLEEP }

	/** Полуширина и высота хитбокса. */
	public static final double R = 0.2, H = 0.45;
	/** «Радиус колеса» — для расчёта качения. */
	public static final double ROLL_RADIUS = 0.22;

	private static final double GRAVITY = 0.08;
	private static final double WALK_SPEED = 0.17;
	private static final double RUN_SPEED = 0.3;
	private static final double FOLLOW_START = 3.0;
	private static final double FOLLOW_STOP = 2.0;
	private static final double TELEPORT_DIST = 24.0;

	public Vec3 pos = Vec3.ZERO, prevPos = Vec3.ZERO;
	public double vx, vy, vz;
	public boolean onGround, inFluid;
	/** Угол качения (рад). */
	public float roll, prevRoll;
	/** Куда «смотрит» питомец (yaw тела, рад): +Z локальной системы. */
	public float facing, prevFacing;
	/** 0 — стоит лицом вперёд, 1 — катится боком (как колесо). */
	public float rollBlend, prevRollBlend;
	public int age;
	public Mode mode = Mode.FOLLOW;
	private ClientLevel level;

	// --- скука ---
	public Idle idle = Idle.NONE;
	public int idleTicks, idleLength;
	private int stillTicks;
	private float sleepAmount, prevSleepAmount;

	// --- поглаживание ---
	public int patTicks;

	// --- выглядывание из кармана ---
	public int peekTicks;
	public int peekSpot;
	private int peekCooldown = 80;
	public static final int PEEK_LENGTH = 70;

	// --- лодка / портал / эмоции ---
	/** Лодка, в которой сидит питомец (null — не в лодке). */
	public Entity boat;
	/** Временно на плече, потому что в лодке нет места. */
	public boolean tempShoulder;
	private boolean inPortalBefore;
	private int portalTalkCooldown;
	private boolean justArrived;
	/** Обиделся (ревность): сидит спиной к игроку. */
	public int sulkTicks;
	/** Дрожит от страха высоты. */
	public int shiverTicks;
	/** Икает. */
	public int hiccupTicks;
	/** Куда посмотреть (например, на говорящего игрока). */
	private Vec3 lookTarget;
	private int lookTicks;
	/** Танец: сколько тиков ещё танцует. */
	private int danceTicks;

	private int drownTalkCooldown = 40;
	private int shoreTalkCooldown;
	private int stuckTicks;

	public EmeraldPet() {
		try {
			mode = Mode.valueOf(PetConfig.get().mode);
		} catch (IllegalArgumentException e) {
			mode = Mode.FOLLOW;
		}
	}

	public boolean isInWorld() {
		return (mode == Mode.FOLLOW || mode == Mode.STAY) && !tempShoulder && !flying;
	}

	/** Сидит на плече (по-настоящему или временно: лодка без места, полёт на элитрах). */
	public boolean onShoulder() {
		return mode == Mode.SHOULDER || tempShoulder || flying;
	}

	/** Летит вместе с игроком на элитрах (сидит на спине). */
	public boolean flying;
	private int landTicks;

	/** Игрок взлетел на элитрах — питомец запрыгивает на спину, а после посадки спрыгивает рядом. */
	private boolean tickFlight(ClientLevel lvl, LocalPlayer player) {
		boolean fallFlying = player.isFallFlying();
		if (fallFlying && mode == Mode.FOLLOW && !flying) {
			flying = true;
			landTicks = 0;
			Sfx.play(lvl, player.position(), Sfx.POP, 0.6f, 1.4f);
			PetEvents.trigger("elytra_shoulder", 600);
		}
		if (!flying) return false;
		if (!fallFlying && player.onGround()) {
			if (++landTicks > 5) {
				flying = false;
				placeNear(player.position(), player);
				vy = 0.3;
				Sfx.play(lvl, pos, Sfx.STONE_STEP, 0.4f, 1.6f);
				return false;
			}
		} else {
			landTicks = 0;
		}
		pos = player.position().add(0, 0.8, 0);
		vx = vy = vz = 0;
		inFluid = false;
		idle = Idle.NONE;
		trail(lvl, pos, true);
		return true;
	}

	public boolean isSleeping() {
		return idle == Idle.SLEEP;
	}

	public void setMode(Mode m) {
		mode = m;
		wakeUp(false);
		PetConfig.get().mode = m.name();
		PetConfig.save();
	}

	// ------------------------------------------------------------------ тик

	public void tick(Minecraft mc) {
		LocalPlayer player = mc.player;
		ClientLevel lvl = mc.level;
		if (player == null || lvl == null) return;
		age++;

		if (lvl != level) {
			boolean travelled = level != null;
			level = lvl;
			placeNear(player.position(), player);
			if (travelled && isInWorld()) {
				// «Запрыгнул» в портал вместе с игроком и выпрыгнул с другой стороны.
				vy = 0.45;
				justArrived = true;
			}
		}
		if (justArrived && age % 2 == 0) {
			justArrived = false;
			for (int i = 0; i < 12; i++) {
				lvl.addParticle(ParticleTypes.PORTAL, pos.x, pos.y + 0.3, pos.z, (Math.random() - 0.5) * 1.5, Math.random(), (Math.random() - 0.5) * 1.5);
			}
			Sfx.play(lvl, pos, Sfx.CHIME, 0.7f, 1.2f);
			PetEvents.trigger("portal_arrive", 0);
		}
		if (sulkTicks > 0) sulkTicks--;
		if (fireTicks > 0) {
			fireTicks--;
			Vec3 c = soundPos();
			if (age % 3 == 0) lvl.addParticle(ParticleTypes.FLAME, c.x + (Math.random() - 0.5) * 0.3, c.y + 0.2, c.z + (Math.random() - 0.5) * 0.3, 0, 0.03, 0);
			if (age % 5 == 0) lvl.addParticle(ParticleTypes.SMOKE, c.x, c.y + 0.35, c.z, 0, 0.04, 0);
		}
		if (shiverTicks > 0) shiverTicks--;
		if (hiccupTicks > 0) hiccupTicks--;
		if (lookTicks > 0) lookTicks--;
		if (portalTalkCooldown > 0) portalTalkCooldown--;

		prevPos = pos;
		prevRoll = roll;
		prevFacing = facing;
		prevRollBlend = rollBlend;
		prevSleepAmount = sleepAmount;
		if (patTicks > 0) patTicks--;

		tickPortal(lvl, player);
		if (tickBoat(lvl, player)) return;
		if (tickFlight(lvl, player)) return;

		if (mode == Mode.POCKET) tickPocket();

		if (!isInWorld()) {
			pos = player.position().add(0, 1.4, 0);
			vx = vy = vz = 0;
			inFluid = false;
			idle = Idle.NONE;
			if (mode == Mode.SHOULDER) trail(lvl, player.position().add(0, player.getEyeHeight(), 0), player.getDeltaMovement().horizontalDistance() > 0.05);
			return;
		}

		if (!lvl.hasChunkAt(BlockPos.containing(pos))) return;

		double dist = pos.distanceTo(player.position());
		if (mode == Mode.FOLLOW && (dist > TELEPORT_DIST || pos.y < lvl.getMinY() - 5)) {
			placeNear(player.position(), player);
			prevPos = pos;
			Sfx.play(lvl, pos, Sfx.CHIME, 0.6f, 1.4f);
			return;
		}

		FluidState fluid = fluidAt(lvl, pos.add(0, 0.1, 0));
		double surface = fluidSurface(lvl, pos.add(0, 0.1, 0));
		boolean wasInFluid = inFluid;
		inFluid = !fluid.isEmpty() && pos.y < surface;

		if (inFluid) {
			wakeUp(false);
			tickInWater(lvl, fluid, surface, wasInFluid);
		} else {
			tickOnLand(lvl, player, dist);
		}

		// --- Поворот и качение ---
		double dx = pos.x - prevPos.x, dz = pos.z - prevPos.z;
		double horiz = Math.sqrt(dx * dx + dz * dz);
		boolean moving = horiz > 0.01 && !inFluid;
		if (moving) {
			facing = approachAngle(facing, (float) Math.atan2(dx, dz), 0.35f);
			roll += (float) (horiz / ROLL_RADIUS);
			rollBlend = Math.min(1f, rollBlend + 0.2f);
			stillTicks = 0;
			trail(lvl, pos.add(0, 0.2, 0), true);
		} else if (!inFluid) {
			// На месте: встаёт ровно и поворачивается к игроку.
			float target = (float) (Math.round(roll / (Math.PI * 2)) * Math.PI * 2);
			roll += (target - roll) * 0.15f;
			rollBlend = Math.max(0f, rollBlend - 0.12f);
			if (idle != Idle.SLEEP && idle != Idle.SPIN && idle != Idle.LOOK) {
				Vec3 to = (lookTicks > 0 && lookTarget != null ? lookTarget : player.getEyePosition()).subtract(pos);
				float toPlayer = (float) Math.atan2(to.x, to.z);
				// Обиделся — сидит спиной.
				facing = approachAngle(facing, sulkTicks > 0 ? toPlayer + (float) Math.PI : toPlayer, 0.15f);
			}
			stillTicks++;
			tickBoredom(lvl);
		} else {
			facing += 0.01f; // медленно крутится на воде
		}

		if (drownTalkCooldown > 0) drownTalkCooldown--;
		if (shoreTalkCooldown > 0) shoreTalkCooldown--;
	}

	// ------------------------------------------------------------------ движение по пути

	private List<Vec3> path = List.of();
	private int pathIndex;
	private Vec3 pathGoal;
	private int repathTimer;
	private int noProgressTicks;
	private Vec3 progressCheckPos = Vec3.ZERO;
	private int stuckTalkCooldown;

	// --- охота за опытом (как кот за лазерной указкой) ---
	private Entity chaseOrb;
	private int chaseCrouch;
	private int chaseTalkCooldown;
	/** 0..1 — «припал к земле» перед прыжком (для рендера). */
	public float crouch, prevCrouch;

	/** Горит после лавы (тиков). */
	public int fireTicks;

	private void tickOnLand(ClientLevel lvl, LocalPlayer player, double dist) {
		if (stuckTalkCooldown > 0) stuckTalkCooldown--;
		if (chaseTalkCooldown > 0) chaseTalkCooldown--;
		prevCrouch = crouch;

		// Оказался внутри блока (поставили блок, сдвинуло поршнем...) — выбираемся.
		if (!free(lvl, pos)) {
			Vec3 out = Navigator.escape(lvl, pos);
			if (out != null) {
				pos = prevPos = out;
				vx = vy = vz = 0;
				path = List.of();
			}
		}

		Vec3 goal = null;
		double speed = WALK_SPEED;
		boolean chasing = false;

		// --- Охота за шариком опыта ---
		if (mode == Mode.FOLLOW && sulkTicks == 0 && !isSleeping()) {
			if (chaseOrb == null || chaseOrb.isRemoved() || chaseOrb.distanceTo(player) > 16) chaseOrb = findOrb(lvl, player);
			if (chaseOrb != null) {
				chasing = true;
				goal = chaseOrb.position();
				double d = goal.distanceTo(pos);
				if (chaseCrouch < 10 && d > 1.5) {
					// Сначала припадает к земле и «прицеливается», как кот.
					chaseCrouch++;
					crouch = Math.min(1f, crouch + 0.2f);
					facing = approachAngle(facing, (float) Math.atan2(goal.x - pos.x, goal.z - pos.z), 0.4f);
					goal = null;
					if (chaseCrouch == 1 && chaseTalkCooldown == 0) {
						chaseTalkCooldown = 900;
						PetEvents.trigger("xp_chase", 600);
					}
				} else {
					crouch = Math.max(0f, crouch - 0.25f);
					speed = RUN_SPEED * 1.25;
					if (d < 1.4 && onGround) {
						// Прыжок-«цап»!
						Vec3 dir = goal.subtract(pos);
						double len = Math.max(0.01, Math.hypot(dir.x, dir.z));
						vx = dir.x / len * 0.32;
						vz = dir.z / len * 0.32;
						vy = 0.38;
						onGround = false;
						Sfx.play(lvl, pos, Sfx.XP, 0.3f, 1.9f);
						Sfx.play(lvl, pos, Sfx.STONE_STEP, 0.3f, 1.8f);
						Emotion.set(Emotion.Kind.HAPPY, 60);
						Mood.feed(3);
						chaseOrb = null;
						chaseCrouch = 0;
					}
				}
			} else {
				chaseCrouch = 0;
				crouch = Math.max(0f, crouch - 0.2f);
			}
		}

		// --- Следовать за игроком ---
		if (!chasing) {
			double startDist = sulkTicks > 0 ? 6.0 : FOLLOW_START;
			double stopDist = sulkTicks > 0 ? 5.0 : FOLLOW_STOP;
			if (mode == Mode.FOLLOW && (dist > startDist || (dist > stopDist && !path.isEmpty()))) {
				goal = player.position();
				speed = dist > 8 ? RUN_SPEED : WALK_SPEED;
			} else {
				path = List.of();
			}
		}

		double wantX = 0, wantZ = 0;
		boolean wantsMove = false;
		Vec3 waypoint = null;
		if (goal != null) {
			wakeUp(true);
			// Пересчитываем путь: раз в секунду, если цель сдвинулась, или если застряли.
			if (--repathTimer <= 0 || pathGoal == null || pathGoal.distanceTo(goal) > 1.5 || path.isEmpty()) {
				repathTimer = 20;
				pathGoal = goal;
				path = Navigator.find(lvl, pos, goal, 24);
				pathIndex = 0;
			}
			// Пропускаем уже пройденные точки.
			while (pathIndex < path.size()) {
				Vec3 w = path.get(pathIndex);
				if (Math.hypot(w.x - pos.x, w.z - pos.z) < 0.35 && Math.abs(w.y - pos.y) < 1.2) pathIndex++;
				else break;
			}
			if (pathIndex < path.size()) {
				waypoint = path.get(pathIndex);
			} else if (path.isEmpty() && pos.distanceTo(goal) < 3) {
				waypoint = goal; // совсем рядом — напрямую
			}
			if (waypoint != null) {
				double tx = waypoint.x - pos.x, tz = waypoint.z - pos.z;
				double len = Math.sqrt(tx * tx + tz * tz);
				if (len > 0.05) {
					double sp = Math.min(speed, Math.max(0.08, len * 0.6));
					wantX = tx / len * sp;
					wantZ = tz / len * sp;
					wantsMove = true;
				}
			}
		}

		double accel = onGround ? 0.35 : 0.08;
		if (wantsMove) {
			vx += (wantX - vx) * accel;
			vz += (wantZ - vz) * accel;
		} else {
			vx *= onGround ? 0.55 : 0.9;
			vz *= onGround ? 0.55 : 0.9;
		}

		vy -= GRAVITY;
		vy *= 0.98;

		boolean[] hit = move(lvl, vx, vy, vz);
		boolean blockedHoriz = hit[0] || hit[2];

		// Прыжок на ступеньку: если следующая точка пути выше или упёрлись в блок.
		boolean needJump = waypoint != null && waypoint.y > pos.y + 0.4 && Math.hypot(waypoint.x - pos.x, waypoint.z - pos.z) < 1.3;
		if (wantsMove && onGround && (needJump || blockedHoriz)) {
			if (free(lvl, pos.add(0, 1.05, 0))) {
				vy = 0.5;
				onGround = false;
				Sfx.play(lvl, pos, Sfx.STONE_STEP, 0.3f, 1.6f);
			}
		}

		// Проверка «застрял»: за 2 секунды почти не сдвинулся, хотя хотел идти.
		if (wantsMove) {
			if (age % 40 == 0) {
				if (pos.distanceTo(progressCheckPos) < 0.3) {
					noProgressTicks += 40;
					path = List.of(); // ищем другой путь
					repathTimer = 0;
					// Небольшой «пинок» в сторону — часто помогает выбраться из угла.
					double side = (age / 40 % 2 == 0) ? 1 : -1;
					vx += -wantZ * side * 1.5;
					vz += wantX * side * 1.5;
					if (noProgressTicks == 80 && stuckTalkCooldown == 0 && !chasing) {
						stuckTalkCooldown = 1200;
						PetEvents.trigger("stuck", 1200);
					}
				} else {
					noProgressTicks = 0;
				}
				progressCheckPos = pos;
			}
		} else {
			noProgressTicks = 0;
		}
		if (chasing && noProgressTicks >= 80) {
			chaseOrb = null; // не достать — бросаем
			noProgressTicks = 0;
		}
		// Совсем застрял и игрок далеко — догоняет «телепортом».
		if (noProgressTicks >= 160 && dist > 5) {
			placeNear(player.position(), player);
			prevPos = pos;
			noProgressTicks = 0;
			path = List.of();
		}
	}

	/** Ближайший шарик опыта рядом с питомцем. */
	private Entity findOrb(ClientLevel lvl, LocalPlayer player) {
		Entity best = null;
		double bestD = 10 * 10;
		for (Entity e : lvl.entitiesForRendering()) {
			if (!"experience_orb".equals(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath())) continue;
			if (e.distanceTo(player) > 14) continue;
			double d = e.position().distanceToSqr(pos);
			if (d < bestD) {
				bestD = d;
				best = e;
			}
		}
		return best;
	}

	private void tickInWater(ClientLevel lvl, FluidState fluid, double surface, boolean wasInFluid) {
		boolean lava = fluid.is(FluidTags.LAVA);
		if (lava) {
			fireTicks = 100; // ещё 5 секунд дымится и горит после лавы
			if (age % 2 == 0) {
				lvl.addParticle(ParticleTypes.FLAME, pos.x + (Math.random() - 0.5) * 0.4, pos.y + 0.1, pos.z + (Math.random() - 0.5) * 0.4, 0, 0.04, 0);
				lvl.addParticle(ParticleTypes.LARGE_SMOKE, pos.x, pos.y + 0.25, pos.z, 0, 0.03, 0);
			}
			if (age % 6 == 0) lvl.addParticle(ParticleTypes.LAVA, pos.x, pos.y + 0.1, pos.z, 0, 0, 0);
			if (age % 15 == 0) Sfx.play(lvl, pos, Sfx.BURN, 0.5f, 1.4f);
		}
		if (!wasInFluid) {
			Mood.onDrowned();
			Sfx.play(lvl, pos, lava ? Sfx.SIZZLE : Sfx.SPLASH, 0.5f, 1.5f);
			for (int i = 0; i < 6; i++) {
				lvl.addParticle(ParticleTypes.SPLASH, pos.x, surface, pos.z, (Math.random() - 0.5) * 0.2, 0.2, (Math.random() - 0.5) * 0.2);
			}
		}

		// Плавать не умеет — лежит плашмя на поверхности, как бревно.
		double targetY = surface - 0.06;
		vy += (targetY - pos.y) * 0.12;
		vy *= 0.7;

		Vec3 flow = fluid.getFlow(lvl, BlockPos.containing(pos.add(0, 0.1, 0)));
		vx = vx * 0.85 + flow.x * 0.025;
		vz = vz * 0.85 + flow.z * 0.025;

		move(lvl, vx, vy, vz);

		if (age % 25 == 0) {
			lvl.addParticle(ParticleTypes.BUBBLE, pos.x, surface - 0.1, pos.z, 0, 0.05, 0);
		}

		if (drownTalkCooldown == 0) {
			drownTalkCooldown = 300;
			PetEvents.trigger(lava ? "lava_burn" : "drowning", 0);
		}
	}

	// ------------------------------------------------------------------ скука

	private void tickBoredom(ClientLevel lvl) {
		if (danceTicks > 0) {
			danceTicks--;
			if (idle == Idle.NONE || idleTicks >= idleLength) {
				Idle[] moves = {Idle.SPIN, Idle.HOP, Idle.WOBBLE, Idle.STRETCH};
				Idle mv = moves[(danceTicks / 20) % moves.length];
				startIdle(mv, 20);
				if (mv == Idle.HOP && onGround) vy = 0.3;
				Sfx.play(lvl, pos, Sfx.CHIME, 0.3f, 0.8f + (danceTicks % 60) / 60f);
			} else {
				idleTicks++;
			}
			return;
		}
		boolean bored = mode == Mode.STAY || stillTicks > 400;
		if (idle != Idle.NONE) {
			idleTicks++;
			if (idle == Idle.SLEEP) {
				sleepAmount = Math.min(1f, sleepAmount + 0.04f);
				if (age % 40 == 0) lvl.addParticle(ParticleTypes.CLOUD, pos.x, pos.y + 0.35, pos.z, 0, 0.02, 0);
				if (age % 160 == 0) Talker.sayAuto("sleep");
			} else if (idleTicks >= idleLength) {
				idle = Idle.NONE;
			}
			return;
		}
		sleepAmount = Math.max(0f, sleepAmount - 0.08f);
		if (!bored) return;

		ThreadLocalRandom r = ThreadLocalRandom.current();
		// Очень долго сидит — засыпает.
		if (mode == Mode.STAY && stillTicks > 2400 && r.nextInt(200) == 0) {
			startIdle(Idle.SLEEP, Integer.MAX_VALUE);
			PetEvents.trigger("fall_asleep", 0);
			return;
		}
		if (r.nextInt(mode == Mode.STAY ? 90 : 220) != 0) return;

		Idle[] pool = {Idle.SPIN, Idle.WOBBLE, Idle.HOP, Idle.LOOK, Idle.STRETCH};
		Idle pick = pool[r.nextInt(pool.length)];
		switch (pick) {
			case SPIN -> startIdle(Idle.SPIN, 30);
			case WOBBLE -> startIdle(Idle.WOBBLE, 50);
			case LOOK -> startIdle(Idle.LOOK, 60);
			case STRETCH -> {
				startIdle(Idle.STRETCH, 40);
				Sfx.play(lvl, pos, Sfx.STONE_STEP, 0.3f, 0.7f);
			}
			case HOP -> {
				startIdle(Idle.HOP, 20);
				if (onGround) vy = 0.3;
				Sfx.play(lvl, pos, Sfx.STONE_STEP, 0.3f, 1.8f);
			}
			default -> {}
		}
		if (r.nextInt(4) == 0) PetEvents.trigger("bored", 900);
	}

	// --- действия по просьбе игрока ---

	public void doHop() {
		wakeUp(false);
		startIdle(Idle.HOP, 20);
		if (isInWorld() && onGround) vy = 0.42;
		Sfx.play(Minecraft.getInstance().level, soundPos(), Sfx.STONE_STEP, 0.4f, 1.8f);
	}

	public void dance() {
		wakeUp(false);
		danceTicks = 160;
		stillTicks = 0;
	}

	public void sleepNow() {
		if (!isInWorld()) return;
		startIdle(Idle.SLEEP, Integer.MAX_VALUE);
	}

	public void wakeUpNow() {
		wakeUp(false);
	}

	public void lookAt(Vec3 target, int ticks) {
		lookTarget = target;
		lookTicks = ticks;
	}

	private void startIdle(Idle a, int length) {
		idle = a;
		idleTicks = 0;
		idleLength = length;
	}

	private void wakeUp(boolean talk) {
		if (idle == Idle.SLEEP && talk) PetEvents.trigger("wake", 0);
		idle = Idle.NONE;
		stillTicks = 0;
	}

	public float sleepAmount(float pt) {
		return Mth.lerp(pt, prevSleepAmount, sleepAmount);
	}

	// ------------------------------------------------------------------ карман

	private void tickPocket() {
		if (peekTicks > 0) {
			peekTicks--;
			if (peekTicks == 0) peekCooldown = 100 + ThreadLocalRandom.current().nextInt(200);
		} else if (--peekCooldown <= 0) {
			peekTicks = PEEK_LENGTH;
			peekSpot = ThreadLocalRandom.current().nextInt(4);
		}
	}

	/** 0..1 — насколько высунулся из кармана. */
	public float peekAmount(float pt) {
		if (peekTicks <= 0) return 0f;
		float t = PEEK_LENGTH - peekTicks + pt;
		float in = Mth.clamp(t / 12f, 0f, 1f);
		float out = Mth.clamp((peekTicks - pt) / 12f, 0f, 1f);
		float v = Math.min(in, out);
		return v * v * (3 - 2 * v);
	}

	// ------------------------------------------------------------------ действия игрока

	/** Клавиша G. */
	public void interact(LocalPlayer player, boolean sneaking) {
		ClientLevel lvl = Minecraft.getInstance().level;
		if (mode == Mode.POCKET) {
			Talker.sayAuto("in_pocket");
			return;
		}
		if (mode == Mode.SHOULDER) {
			putDown(player);
			Talker.sayAuto("put_down");
			return;
		}
		if (pos.distanceTo(player.position()) > 5) {
			Talker.sayAuto("too_far");
			return;
		}
		if (inFluid && !sneaking) {
			Vec3 spot = findLand(lvl, player);
			if (spot != null) {
				pos = prevPos = spot;
				vx = vy = vz = 0;
				inFluid = false;
				Sfx.happy(lvl, pos);
				sparkle(lvl, ParticleTypes.HAPPY_VILLAGER);
				Mood.onRescued();
				Talker.sayAuto("rescued");
				return;
			}
		}
		setMode(Mode.SHOULDER);
		Sfx.play(lvl, pos, Sfx.POP, 0.6f, 1.3f);
		Talker.sayAuto(inFluid ? "rescued" : "shoulder");
		inFluid = false;
	}

	/** Клавиша H. */
	public void togglePocket(LocalPlayer player) {
		ClientLevel lvl = Minecraft.getInstance().level;
		if (mode == Mode.POCKET) {
			putDown(player);
			Sfx.play(lvl, pos, Sfx.CHIME, 0.7f, 1.5f);
			Talker.sayAuto("out_of_pocket");
		} else {
			if (isInWorld() && pos.distanceTo(player.position()) > 6) {
				Talker.sayAuto("too_far");
				return;
			}
			setMode(Mode.POCKET);
			peekTicks = 0;
			peekCooldown = 60;
			Sfx.play(lvl, player.position(), Sfx.POP, 0.6f, 0.9f);
			Talker.sayAuto("pocket");
		}
	}

	/** Клавиша J. */
	public void toggleStay() {
		if (mode == Mode.FOLLOW) {
			setMode(Mode.STAY);
			Talker.sayAuto("stay");
		} else if (mode == Mode.STAY) {
			setMode(Mode.FOLLOW);
			Talker.sayAuto("follow");
		}
	}

	/** Погладили (Shift + ПКМ пустой рукой). */
	public void pat() {
		ClientLevel lvl = Minecraft.getInstance().level;
		patTicks = 10;
		boolean wasSleeping = isSleeping();
		wakeUp(false);
		stillTicks = 0;
		Sfx.play(lvl, soundPos(), Sfx.XP, 0.35f, 1.7f);
		Sfx.play(lvl, soundPos(), Sfx.CHIME, 0.4f, 1.6f);
		sparkle(lvl, ParticleTypes.HEART);
		Mood.onPat();
		if (sulkTicks > 0) {
			sulkTicks = 0;
			PetEvents.trigger("forgive", 0);
		} else {
			PetEvents.trigger(wasSleeping ? "wake" : Mood.hungry() ? "pat_hungry" : "pat", 60);
		}
	}

	// ------------------------------------------------------------------ лодка

	/** true — питомец сейчас едет в лодке/на плече из-за лодки, остальную физику пропускаем. */
	private boolean tickBoat(ClientLevel lvl, LocalPlayer player) {
		Entity vehicle = player.getVehicle();
		boolean isBoat = vehicle != null && isBoatType(vehicle);
		if (!isBoat || (mode != Mode.FOLLOW && boat == null && !tempShoulder)) {
			if (boat != null || tempShoulder) {
				// Игрок вышел из лодки — питомец выпрыгивает рядом.
				boat = null;
				tempShoulder = false;
				placeNear(player.position(), player);
				vy = 0.35;
				Sfx.play(lvl, pos, Sfx.STONE_STEP, 0.4f, 1.6f);
			}
			return false;
		}
		String id = BuiltInRegistries.ENTITY_TYPE.getKey(vehicle.getType()).getPath();
		boolean hasSeat = !id.contains("chest") && vehicle.getPassengers().size() < 2;
		if (hasSeat) {
			if (boat == null) {
				boat = vehicle;
				tempShoulder = false;
				Sfx.play(lvl, pos, Sfx.STONE_STEP, 0.4f, 1.4f);
				PetEvents.trigger("boat_in", 0);
			}
			// Сиденье пассажира — сзади.
			float yaw = vehicle.getYRot() * Mth.DEG_TO_RAD;
			double fx = -Math.sin(yaw), fz = Math.cos(yaw);
			pos = vehicle.position().add(-fx * 0.6, 0.25, -fz * 0.6);
			facing = (float) Math.atan2(fx, fz);
			rollBlend = 0;
			roll = 0;
			inFluid = false;
			vx = vy = vz = 0;
		} else {
			if (!tempShoulder) {
				tempShoulder = true;
				boat = null;
				PetEvents.trigger("boat_full", 0);
			}
			pos = player.position().add(0, 1.4, 0);
		}
		return true;
	}

	private static boolean isBoatType(Entity e) {
		String id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
		return id.endsWith("boat") || id.endsWith("raft");
	}

	// ------------------------------------------------------------------ портал

	private void tickPortal(ClientLevel lvl, LocalPlayer player) {
		BlockPos feet = player.blockPosition();
		String id = BuiltInRegistries.BLOCK.getKey(lvl.getBlockState(feet).getBlock()).getPath();
		boolean inPortal = id.endsWith("portal") && !id.contains("frame");
		if (inPortal && !inPortalBefore) {
			if (isInWorld()) {
				// Подкатывается к игроку и «запрыгивает» в портал вместе с ним.
				Vec3 target = Vec3.atBottomCenterOf(feet).add(0, 0.05, 0);
				if (free(lvl, target)) {
					pos = target;
					vy = 0.3;
				}
				if (portalTalkCooldown == 0) PetEvents.trigger("portal_enter", 0);
			} else if (portalTalkCooldown == 0) {
				PetEvents.trigger("portal_enter_held", 0);
			}
			portalTalkCooldown = 200;
		}
		inPortalBefore = inPortal;
	}

	// ------------------------------------------------------------------ прятки

	/** Ищет место в 6–12 блоках, откуда игрок питомца не видит. */
	public Vec3 findHidingSpot(LocalPlayer player) {
		ClientLevel lvl = Minecraft.getInstance().level;
		if (lvl == null) return null;
		ThreadLocalRandom r = ThreadLocalRandom.current();
		Vec3 eye = player.getEyePosition();
		for (int attempt = 0; attempt < 300; attempt++) {
			double ang = r.nextDouble() * Math.PI * 2;
			double dist = 6 + r.nextDouble() * 6;
			int x = (int) Math.floor(player.getX() + Math.cos(ang) * dist);
			int z = (int) Math.floor(player.getZ() + Math.sin(ang) * dist);
			for (int dy = 3; dy >= -3; dy--) {
				BlockPos bp = new BlockPos(x, player.getBlockY() + dy, z);
				Vec3 spot = new Vec3(x + 0.5, bp.getY() + 0.01, z + 0.5);
				if (!lvl.getFluidState(bp).isEmpty() || !hasSolidBelow(lvl, spot.add(0, 0.1, 0)) || !free(lvl, spot)) continue;
				BlockHitResult hit = lvl.clip(new ClipContext(eye, spot.add(0, 0.25, 0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
				if (hit.getType() != HitResult.Type.MISS) return spot; // за чем-то спрятан
			}
		}
		return null;
	}

	public void hideAt(Vec3 spot) {
		pos = prevPos = spot;
		vx = vy = vz = 0;
		mode = Mode.STAY;
		idle = Idle.NONE;
		Minecraft.getInstance().level.addParticle(ParticleTypes.POOF, spot.x, spot.y + 0.3, spot.z, 0, 0.05, 0);
	}

	public void callToPlayer(LocalPlayer player) {
		if (!isInWorld()) setMode(Mode.FOLLOW);
		placeNear(player.position(), player);
		prevPos = pos;
		Sfx.play(Minecraft.getInstance().level, pos, Sfx.CHIME, 0.7f, 1.3f);
	}

	private void putDown(LocalPlayer player) {
		Vec3 look = player.getViewVector(1f);
		Vec3 front = player.position().add(look.x * 1.2, 0.3, look.z * 1.2);
		ClientLevel lvl = Minecraft.getInstance().level;
		pos = free(lvl, front) ? front : player.position().add(0, 0.3, 0);
		prevPos = pos;
		vx = vy = vz = 0;
		setMode(Mode.FOLLOW);
	}

	public void sparkle(ClientLevel lvl, ParticleOptions particle) {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		Vec3 c = soundPos();
		for (int i = 0; i < 6; i++) {
			lvl.addParticle(particle, c.x + (r.nextDouble() - 0.5) * 0.6, c.y + 0.2 + r.nextDouble() * 0.4, c.z + (r.nextDouble() - 0.5) * 0.6, 0, 0.02, 0);
		}
	}

	private void trail(ClientLevel lvl, Vec3 at, boolean moving) {
		if (!moving || age % 3 != 0) return;
		ParticleOptions p = Accessories.trailParticle();
		if (p == null) return;
		ThreadLocalRandom r = ThreadLocalRandom.current();
		lvl.addParticle(p, at.x + (r.nextDouble() - 0.5) * 0.2, at.y, at.z + (r.nextDouble() - 0.5) * 0.2, 0, 0.01, 0);
	}

	/** Попадает ли луч взгляда игрока в питомца. */
	public boolean isLookedAt(LocalPlayer player, double reach) {
		if (!isInWorld()) return false;
		Vec3 eye = player.getEyePosition();
		Vec3 end = eye.add(player.getViewVector(1f).scale(reach));
		return box(pos).inflate(0.15).clip(eye, end).isPresent();
	}

	// ------------------------------------------------------------------ физика

	private static AABB box(Vec3 p) {
		return new AABB(p.x - R, p.y, p.z - R, p.x + R, p.y + H, p.z + R);
	}

	private static boolean free(ClientLevel lvl, Vec3 p) {
		return lvl != null && PetPhysics.free(lvl, box(p));
	}

	private boolean[] move(ClientLevel lvl, double dx, double dy, double dz) {
		boolean hy = sweep(lvl, 1, dy);
		if (hy) {
			if (dy < 0) onGround = true;
			vy = 0;
		} else if (Math.abs(dy) > 1e-4) {
			onGround = false;
		}
		boolean hx = sweep(lvl, 0, dx);
		if (hx) vx = 0;
		boolean hz = sweep(lvl, 2, dz);
		if (hz) vz = 0;
		if (!hy && !free(lvl, pos.add(0, -0.02, 0))) onGround = true;
		return new boolean[]{hx, hy, hz};
	}

	private boolean sweep(ClientLevel lvl, int axis, double d) {
		if (Math.abs(d) < 1e-6) return false;
		int steps = Math.max(1, (int) Math.ceil(Math.abs(d) / 0.2));
		double step = d / steps;
		for (int i = 0; i < steps; i++) {
			Vec3 next = switch (axis) {
				case 0 -> pos.add(step, 0, 0);
				case 1 -> pos.add(0, step, 0);
				default -> pos.add(0, 0, step);
			};
			if (free(lvl, next)) {
				pos = next;
			} else {
				return true;
			}
		}
		return false;
	}

	private static FluidState fluidAt(ClientLevel lvl, Vec3 p) {
		return lvl.getFluidState(BlockPos.containing(p));
	}

	private static double fluidSurface(ClientLevel lvl, Vec3 p) {
		BlockPos bp = BlockPos.containing(p);
		FluidState fs = lvl.getFluidState(bp);
		if (fs.isEmpty()) return Double.NEGATIVE_INFINITY;
		while (!lvl.getFluidState(bp.above()).isEmpty() && bp.getY() < lvl.getMaxY()) {
			bp = bp.above();
		}
		return bp.getY() + lvl.getFluidState(bp).getHeight(lvl, bp);
	}

	private static boolean hasSolidBelow(ClientLevel lvl, Vec3 p) {
		BlockPos below = BlockPos.containing(p.x, p.y - 0.5, p.z);
		return !lvl.getBlockState(below).getCollisionShape(lvl, below).isEmpty();
	}

	private Vec3 findLand(ClientLevel lvl, LocalPlayer player) {
		BlockPos base = player.blockPosition();
		Vec3 best = null;
		double bestD = Double.MAX_VALUE;
		for (int dx = -3; dx <= 3; dx++) {
			for (int dz = -3; dz <= 3; dz++) {
				for (int dy = -2; dy <= 2; dy++) {
					BlockPos bp = base.offset(dx, dy, dz);
					Vec3 spot = new Vec3(bp.getX() + 0.5, bp.getY(), bp.getZ() + 0.5);
					if (!lvl.getFluidState(bp).isEmpty()) continue;
					if (!hasSolidBelow(lvl, spot.add(0, 0.1, 0))) continue;
					if (!free(lvl, spot.add(0, 0.01, 0))) continue;
					double d = spot.distanceToSqr(player.position());
					if (d < bestD) {
						bestD = d;
						best = spot.add(0, 0.01, 0);
					}
				}
			}
		}
		return best;
	}

	private void placeNear(Vec3 target, LocalPlayer player) {
		ClientLevel lvl = Minecraft.getInstance().level;
		float yaw = player.getYRot() * Mth.DEG_TO_RAD;
		Vec3 p = target.add(Math.cos(yaw) * 1.0 + Math.sin(yaw) * 1.0, 0.1, Math.sin(yaw) * 1.0 - Math.cos(yaw) * 1.0);
		for (int i = 0; i < 6 && lvl != null && !free(lvl, p); i++) p = p.add(0, 0.5, 0);
		if (lvl != null && !free(lvl, p)) p = target.add(0, 0.1, 0);
		pos = prevPos = p;
		vx = vy = vz = 0;
		inFluid = false;
	}

	// ------------------------------------------------------------------ интерполяция

	private static float approachAngle(float from, float to, float k) {
		float d = to - from;
		while (d > Math.PI) d -= (float) (Math.PI * 2);
		while (d < -Math.PI) d += (float) (Math.PI * 2);
		return from + d * k;
	}

	public Vec3 lerpPos(float pt) {
		return new Vec3(Mth.lerp(pt, prevPos.x, pos.x), Mth.lerp(pt, prevPos.y, pos.y), Mth.lerp(pt, prevPos.z, pos.z));
	}

	public float lerpRoll(float pt) {
		return Mth.lerp(pt, prevRoll, roll);
	}

	public float lerpRollBlend(float pt) {
		return Mth.lerp(pt, prevRollBlend, rollBlend);
	}

	public float lerpFacing(float pt) {
		float d = facing - prevFacing;
		while (d > Math.PI) d -= (float) (Math.PI * 2);
		while (d < -Math.PI) d += (float) (Math.PI * 2);
		return prevFacing + d * pt;
	}

	public Vec3 soundPos() {
		LocalPlayer p = Minecraft.getInstance().player;
		if (!isInWorld() && boat == null && p != null) return p.position().add(0, p.getEyeHeight(), 0);
		return pos;
	}
}
