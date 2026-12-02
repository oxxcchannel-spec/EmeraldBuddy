package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Слова игрока меняют характер и поведение питомца:
 * «называй меня Алиш», «будь веселее», «не болтай», «я люблю строить», «сиди», «потанцуй», «ты молодец»...
 * Всё запоминается в конфиге и попадает в подсказку для ИИ.
 */
public final class Behavior {
	private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
	private static final Pattern NICK = Pattern.compile("^(?:называй меня|зови меня|меня зовут)\\s+(.{1,24})$", FLAGS);
	private static final Pattern BE = Pattern.compile("^(?:будь|стань|веди себя)\\s+(.{2,60})$", FLAGS);
	private static final Pattern DONT = Pattern.compile("^не\\s+(шути|говори|упоминай|рассказывай|спрашивай|ругайся)\\s+(.{2,60})$", FLAGS);
	private static final Pattern LIKE = Pattern.compile("^(?:я люблю|мне нравится|обожаю)\\s+(.{2,60})$", FLAGS);
	private static final Pattern DISLIKE = Pattern.compile("^(?:я не люблю|мне не нравится|ненавижу)\\s+(.{2,60})$", FLAGS);
	private static final Pattern FAVORITE = Pattern.compile("^мо[йяеи] любим(?:ый|ая|ое|ые)\\s+(\\S+)\\s*(?:это|—|-|:)?\\s*(.{1,40})$", FLAGS);
	private static final Pattern FORGET_FACT = Pattern.compile("^забудь,?\\s+(?:что|про)\\s+(.{2,60})$", FLAGS);
	private static final Pattern MUTE = Pattern.compile("^(?:замолчи|помолчи|не болтай)\\s+(?:на\\s+)?(\\d+)\\s*мин", FLAGS);

	private static long mutedUntil;

	private Behavior() {}

	/** Молчит ли питомец сейчас (только для самостоятельных реплик). */
	public static boolean muted() {
		return System.currentTimeMillis() < mutedUntil;
	}

	/** Реакция на слова игрока. null — это не команда/просьба, пусть отвечает «мозг». */
	public static String handle(String question) {
		PetConfig c = PetConfig.get();
		String q = question.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[!?.]+$", "").strip();
		EmeraldPet pet = EmeraldBuddyClient.pet();
		LocalPlayer player = Minecraft.getInstance().player;
		Matcher m;

		// --- Как меня называть ---
		if ((m = NICK.matcher(q)).find()) {
			String orig = question.strip().replaceAll("[!?.]+$", "").strip();
			c.playerNickname = capitalize(orig.substring(Math.max(0, orig.length() - m.group(1).length())));
			PetConfig.save();
			Emotion.set(Emotion.Kind.HAPPY, 60);
			return "Хорошо, " + c.playerNickname + "! Запомнил.";
		}

		// --- Болтливость ---
		if ((m = MUTE.matcher(q)).find()) {
			int min = Integer.parseInt(m.group(1));
			mutedUntil = System.currentTimeMillis() + min * 60_000L;
			Emotion.set(Emotion.Kind.SAD, 60);
			return "Молчу " + min + " мин... Но если спросишь — отвечу.";
		}
		if (q.matches("^(помолчи|молчи|не болтай|меньше болтай|говори меньше|ты слишком много болтаешь|хватит болтать)$")) {
			c.chattiness = 0;
			PetConfig.save();
			Emotion.set(Emotion.Kind.SAD, 60);
			return "Ладно... буду говорить, только когда спросишь.";
		}
		if (q.matches("^(говори больше|болтай больше|поболтай|болтай|говори чаще)$")) {
			c.chattiness = 2;
			PetConfig.save();
			Emotion.set(Emotion.Kind.HAPPY, 60);
			return "Ура! Теперь буду болтать сколько угодно!";
		}
		if (q.matches("^(говори нормально|болтай нормально|как обычно)$")) {
			c.chattiness = 1;
			PetConfig.save();
			return "Хорошо, буду говорить как обычно.";
		}

		// --- Характер по просьбе ---
		if ((m = BE.matcher(q)).find()) {
			String what = m.group(1).strip();
			Personality p = personalityFromWords(what);
			if (p != null) {
				c.personality = p.id;
				PetConfig.save();
				Brain.clearHistory();
				Emotion.set(Emotion.Kind.SURPRISED, 50);
				return "Хорошо! Теперь я " + p.title + ".";
			}
			addTrait("будь " + what);
			Emotion.set(Emotion.Kind.THINKING, 50);
			return "Постараюсь быть " + what + "!";
		}
		if ((m = DONT.matcher(q)).find()) {
			addTrait("не " + m.group(1) + " " + m.group(2));
			Emotion.set(Emotion.Kind.NEUTRAL, 40);
			return "Понял, больше не буду.";
		}
		if (q.matches("^(забудь все просьбы|будь как раньше|забудь просьбы)$")) {
			c.traits.clear();
			PetConfig.save();
			return "Всё, я снова такой, как был!";
		}

		// --- Факты об игроке ---
		if ((m = FAVORITE.matcher(q)).find()) {
			addFact("любимый " + m.group(1) + " — " + m.group(2).strip());
			Emotion.set(Emotion.Kind.HAPPY, 50);
			return "Запомню! " + capitalize(m.group(2).strip()) + " — отличный выбор.";
		}
		if ((m = DISLIKE.matcher(q)).find()) {
			addFact("не любит " + m.group(1).strip());
			return "Понял, " + m.group(1).strip() + " — не твоё. Запомнил.";
		}
		if ((m = LIKE.matcher(q)).find() && !q.contains("тебя")) {
			addFact("любит " + m.group(1).strip());
			Emotion.set(Emotion.Kind.HAPPY, 50);
			return "Ого, " + m.group(1).strip() + "! Запомню.";
		}
		if (q.matches("^что ты (обо|про) мне знаешь$") || q.equals("что ты обо мне помнишь")) {
			StringBuilder sb = new StringBuilder();
			if (!c.playerNickname.isBlank()) sb.append("Тебя зовут ").append(c.playerNickname).append(". ");
			if (c.facts.isEmpty()) sb.append("Ты мне ещё почти ничего о себе не рассказывал!");
			else sb.append("Я знаю, что ты: ").append(String.join("; ", c.facts)).append(".");
			return sb.toString();
		}
		if ((m = FORGET_FACT.matcher(q)).find()) {
			String what = m.group(1);
			boolean removed = c.facts.removeIf(f -> f.contains(what) || what.contains(f));
			PetConfig.save();
			return removed ? "Забыл." : "Я такого и не помнил.";
		}

		// --- Действия голосом ---
		if (pet != null && player != null) {
			if (q.matches("^(сиди|сидеть|стой|жди|жди тут|подожди|стоять)$")) {
				if (pet.mode == EmeraldPet.Mode.FOLLOW) pet.toggleStay();
				return "Сижу!";
			}
			if (q.matches("^(за мной|иди за мной|иди сюда|ко мне|пошли|идем|пойдем|догоняй)$")) {
				pet.callToPlayer(player);
				Emotion.set(Emotion.Kind.HAPPY, 40);
				return "Качусь!";
			}
			if (q.matches("^(на плечо|залезай на плечо|садись на плечо|прыгай на плечо)$")) {
				if (!pet.onShoulder()) pet.setMode(EmeraldPet.Mode.SHOULDER);
				return "Оп! Я на плече.";
			}
			if (q.matches("^(в карман|прячься|спрячься в карман|залезай в карман)$")) {
				if (pet.mode != EmeraldPet.Mode.POCKET) pet.setMode(EmeraldPet.Mode.POCKET);
				return "Прячусь!";
			}
			if (q.matches("^(прыгни|подпрыгни|прыжок)$")) {
				pet.doHop();
				return "Хоп!";
			}
			if (q.matches("^(покрутись|потанцуй|танцуй|станцуй|покружись)$")) {
				pet.dance();
				Emotion.set(Emotion.Kind.HAPPY, 120);
				return "Смотри, как я умею!";
			}
			if (q.matches("^(спи|иди спать|поспи|ложись спать)$")) {
				pet.sleepNow();
				return "Хорошо... Спокойной ночи...";
			}
			if (q.matches("^(проснись|подъем|вставай|не спи)$")) {
				pet.wakeUpNow();
				return "А? Я не сплю!";
			}
		}

		// --- Похвала, обида, чувства игрока (эмоции; ответ даёт «мозг», если есть ИИ) ---
		boolean ai = AiConnector.current() != null;
		if (q.matches(".*(молодец|умница|хороший|ты лучший|люблю тебя|обожаю тебя|красавчик|милашка).*")) {
			Mood.change(10);
			Emotion.set(Emotion.Kind.LOVE, 100);
			return ai ? null : Brain.reaction("praised");
		}
		if (q.matches(".*(дурак|глупый|плохой|тупой|ненавижу тебя|бесишь|отстань|уродливый).*")) {
			Mood.change(-10);
			if (pet != null) pet.sulkTicks = 300;
			Emotion.set(Emotion.Kind.ANGRY, 100);
			return ai ? null : Brain.reaction("insulted");
		}
		if (q.matches(".*мне (грустно|плохо|скучно|одиноко|страшно).*")) {
			Emotion.set(Emotion.Kind.LOVE, 100);
			return ai ? null : Brain.reaction("comfort");
		}
		return null;
	}

	private static Personality personalityFromWords(String w) {
		if (w.startsWith("весел") || w.startsWith("радост") || w.startsWith("позитив")) return Personality.CHEERFUL;
		if (w.startsWith("ворчлив") || w.startsWith("злее") || w.startsWith("злым") || w.startsWith("сердит")) return Personality.GRUMPY;
		if (w.startsWith("умне") || w.startsWith("умным") || w.startsWith("серьезн")) return Personality.SMART;
		if (w.startsWith("ласков") || w.startsWith("нежн") || w.startsWith("добр")) return Personality.AFFECTIONATE;
		if (w.startsWith("стеснит") || w.startsWith("скромн")) return Personality.SHY;
		if (w.startsWith("пират")) return Personality.PIRATE;
		return null;
	}

	private static void addTrait(String t) {
		List<String> list = PetConfig.get().traits;
		list.remove(t);
		list.add(t);
		while (list.size() > 8) list.remove(0);
		PetConfig.save();
		Brain.clearHistory();
	}

	public static void addFact(String f) {
		List<String> list = PetConfig.get().facts;
		list.remove(f);
		list.add(f);
		while (list.size() > 20) list.remove(0);
		PetConfig.save();
	}

	/** Описание для ИИ: как звать игрока, его просьбы и что о нём известно. */
	public static String forPrompt() {
		PetConfig c = PetConfig.get();
		StringBuilder sb = new StringBuilder();
		if (!c.playerNickname.isBlank()) sb.append("Называй игрока «").append(c.playerNickname).append("». ");
		if (!c.traits.isEmpty()) sb.append("Игрок просил тебя: ").append(String.join("; ", c.traits)).append(". Обязательно выполняй эти просьбы. ");
		if (!c.facts.isEmpty()) sb.append("Ты знаешь об игроке: ").append(String.join("; ", c.facts)).append(". ");
		sb.append(switch (c.chattiness) {
			case 0 -> "Отвечай очень коротко. ";
			case 2 -> "Ты очень болтливый. ";
			default -> "";
		});
		return sb.toString();
	}

	private static String capitalize(String s) {
		s = s.strip();
		return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}
}
