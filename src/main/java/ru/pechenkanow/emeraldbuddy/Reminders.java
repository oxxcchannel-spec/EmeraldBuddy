package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** «Напомни через 10 минут вытащить печку». */
public final class Reminders {
	private record Reminder(long at, String text) {}

	private static final List<Reminder> LIST = new ArrayList<>();
	private static final Pattern PATTERN = Pattern.compile(
			"напомни(?:\\s+мне)?\\s+через\\s+(\\d+|минуту|полчаса|час)\\s*(секунд\\S*|сек|минут\\S*|мин|час\\S*)?\\s*,?\\s*(.*)",
			Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	private Reminders() {}

	/** Пытается понять напоминание в вопросе. Возвращает ответ питомца или null. */
	public static String tryParse(String question) {
		Matcher m = PATTERN.matcher(question.toLowerCase(Locale.ROOT).strip());
		if (!m.find()) return null;
		String num = m.group(1);
		String unit = m.group(2) == null ? "" : m.group(2);
		long seconds;
		switch (num) {
			case "минуту" -> seconds = 60;
			case "полчаса" -> seconds = 1800;
			case "час" -> seconds = 3600;
			default -> {
				long n = Long.parseLong(num);
				if (unit.startsWith("сек")) seconds = n;
				else if (unit.startsWith("час")) seconds = n * 3600;
				else seconds = n * 60;
			}
		}
		String text = m.group(3).strip();
		if (text.isEmpty()) text = "ты просил напомнить!";
		add(seconds, text);
		return "Хорошо! Напомню через " + human(seconds) + ": " + text;
	}

	public static void add(long seconds, String text) {
		LIST.add(new Reminder(System.currentTimeMillis() + seconds * 1000, text));
	}

	public static void tick(Minecraft mc) {
		if (LIST.isEmpty() || mc.level == null) return;
		long now = System.currentTimeMillis();
		Iterator<Reminder> it = LIST.iterator();
		while (it.hasNext()) {
			Reminder r = it.next();
			if (now >= r.at) {
				it.remove();
				EmeraldPet pet = EmeraldBuddyClient.pet();
				if (pet != null) {
					Sfx.play(mc.level, pet.soundPos(), Sfx.CHIME, 1f, 1.2f);
					Sfx.play(mc.level, pet.soundPos(), Sfx.XP, 0.6f, 0.8f);
				}
				Talker.say("Напоминаю: " + r.text + "!");
				return; // по одному за тик
			}
		}
	}

	public static int count() {
		return LIST.size();
	}

	private static String human(long s) {
		if (s < 60) return s + " сек";
		if (s < 3600) return (s / 60) + " мин";
		return (s / 3600) + " ч" + (s % 3600 >= 60 ? " " + (s % 3600 / 60) + " мин" : "");
	}
}
