package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Журнал похода за «день». Рассказывает итоги, когда ложишься спать или темнеет,
 * — но только если день был насыщенным.
 */
public final class Journal {
	private static double distance;
	private static int kills;
	private static int ores;
	private static int blocks;
	private static int deaths;
	private static int levels;
	private static Vec3 lastPos;
	private static boolean wasSleeping, wasDark;
	private static int darkCheck;

	private Journal() {}

	public static void addKill() { kills++; }
	public static void addOre() { ores++; }
	public static void addBlock() { blocks++; }
	public static void addDeath() { deaths++; }
	public static void addLevel() { levels++; }

	public static void tick(Minecraft mc) {
		LocalPlayer p = mc.player;
		if (p == null || mc.level == null) return;
		Vec3 now = p.position();
		if (lastPos != null) {
			double d = now.distanceTo(lastPos);
			if (d < 10) distance += d; // телепорты не считаем
		}
		lastPos = now;

		// Конец дня №1: игрок лёг спать.
		boolean sleeping = p.isSleeping();
		if (sleeping && !wasSleeping) endOfDay();
		wasSleeping = sleeping;

		// Конец дня №2: стемнело (смотрим на освещённость неба над игроком).
		if (++darkCheck % 100 == 0) {
			BlockPos above = p.blockPosition().above(2);
			if (mc.level.canSeeSky(above)) {
				boolean dark = mc.level.getMaxLocalRawBrightness(above) <= 7;
				if (dark && !wasDark) {
					PetEvents.trigger("night_soon", 6000);
					endOfDay();
				}
				wasDark = dark;
			}
		}
	}

	private static boolean busy() {
		// «Насыщенный день» — хотя бы два заметных достижения.
		int score = (distance > 1500 ? 1 : 0) + (kills >= 8 ? 1 : 0) + (ores >= 3 ? 1 : 0) + (blocks >= 200 ? 1 : 0) + (levels >= 3 ? 1 : 0);
		return score >= 2;
	}

	/** Последний игровой день, за который уже рассказали итоги. */
	private static long lastReportDay = -1;
	private static long lastReportMs;

	private static void endOfDay() {
		Minecraft mc = Minecraft.getInstance();
		long day = mc.level == null ? 0 : mc.level.getGameTime() / 24000L;
		// Не чаще одного раза за игровой день и не чаще раза в 40 минут реального времени.
		boolean tooSoon = day == lastReportDay || System.currentTimeMillis() - lastReportMs < 40 * 60_000L;
		if (busy() && !tooSoon && !Talker.inConversation()) {
			lastReportDay = day;
			lastReportMs = System.currentTimeMillis();
			Talker.say(report(true), true, Talker.Priority.AUTO);
			reset();
		}
	}

	public static String report(boolean endOfDay) {
		StringBuilder sb = new StringBuilder(endOfDay ? "Вот это был день! " : "Пока что ");
		sb.append("мы прошли ").append(distance >= 1000 ? String.format("%.1f км", distance / 1000) : (int) distance + " блоков");
		if (kills > 0) sb.append(", победили мобов: ").append(kills);
		if (blocks > 0) sb.append(", сломали блоков: ").append(blocks);
		if (ores > 0) sb.append(", нашли ценной руды: ").append(ores);
		if (levels > 0) sb.append(", новых уровней: ").append(levels);
		if (deaths > 0) sb.append(", а ещё ты умер ").append(deaths).append(" раз(а)");
		sb.append(".");
		return sb.toString();
	}

	public static void reset() {
		distance = 0;
		kills = ores = blocks = deaths = levels = 0;
	}
}
