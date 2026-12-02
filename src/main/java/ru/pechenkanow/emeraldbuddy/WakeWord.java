package ru.pechenkanow.emeraldbuddy;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Узнаёт обращение по имени: «Изи, что там?», «Эй, Изи», «Иззи!», «Easy, привет».
 * Распознавание речи часто пишет имя чуть по-разному, поэтому проверяем несколько вариантов.
 */
public final class WakeWord {
	private static String cachedName = "";
	private static Set<String> variants = Set.of();

	private WakeWord() {}

	/**
	 * Если в начале фразы (первые три слова) есть имя питомца — возвращает текст после имени
	 * (может быть пустым: «Изи!»). Иначе null.
	 */
	public static String match(String text) {
		if (text == null) return null;
		refresh();
		String[] words = text.strip().split("\\s+");
		for (int i = 0; i < Math.min(3, words.length); i++) {
			String w = clean(words[i]);
			if (w.isEmpty()) continue;
			if (isName(w)) {
				StringBuilder rest = new StringBuilder();
				for (int j = i + 1; j < words.length; j++) rest.append(words[j]).append(' ');
				return rest.toString().replaceFirst("^[\\s,.!?—-]+", "").strip();
			}
		}
		return null;
	}

	/** Есть ли имя где угодно во фразе (для «слушает других»). */
	public static boolean mentioned(String text) {
		if (text == null) return false;
		refresh();
		for (String w : text.split("\\s+")) if (isName(clean(w))) return true;
		return false;
	}

	private static boolean isName(String w) {
		if (variants.contains(w)) return true;
		// Длинные имена — допускаем одну ошибку распознавания.
		if (cachedName.length() >= 5) {
			for (String v : variants) if (v.length() >= 5 && distance(v, w) <= 1) return true;
		}
		return false;
	}

	private static void refresh() {
		String name = clean(PetConfig.get().name);
		if (name.equals(cachedName)) return;
		cachedName = name;
		Set<String> v = new LinkedHashSet<>();
		v.add(name);
		String lat = translit(name);
		v.add(lat);
		// Падежи и ласковые формы: Изи → Изю, Изька; Кристалл → Кристаллик.
		if (name.length() >= 3) {
			v.add(name + "к");
			v.add(name + "чка");
			String stem = name.substring(0, name.length() - 1);
			v.add(stem + "я");
			v.add(stem + "ю");
			v.add(stem + "е");
			v.add(stem + "у");
			v.add(stem + "а");
		}
		// Удвоенные согласные, как часто пишет распознавание: Изи → Иззи.
		for (int i = 1; i < name.length(); i++) {
			char c = name.charAt(i);
			if ("бвгджзклмнпрстфхцчшщ".indexOf(c) >= 0) {
				v.add(name.substring(0, i) + c + name.substring(i));
			}
		}
		// Частые английские написания.
		if (lat.startsWith("iz")) {
			v.add("izzy");
			v.add("izzi");
			v.add("easy");
			v.add("isi");
			v.add("izi");
		}
		v.removeIf(x -> x.length() < 2);
		variants = v;
	}

	private static String clean(String w) {
		return w.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]", "");
	}

	private static String translit(String s) {
		String[] ru = {"а", "б", "в", "г", "д", "е", "ж", "з", "и", "й", "к", "л", "м", "н", "о", "п", "р", "с", "т", "у", "ф", "х", "ц", "ч", "ш", "щ", "ъ", "ы", "ь", "э", "ю", "я"};
		String[] en = {"a", "b", "v", "g", "d", "e", "zh", "z", "i", "y", "k", "l", "m", "n", "o", "p", "r", "s", "t", "u", "f", "h", "ts", "ch", "sh", "sch", "", "y", "", "e", "yu", "ya"};
		StringBuilder sb = new StringBuilder();
		for (char ch : s.toCharArray()) {
			String c = String.valueOf(ch);
			int idx = -1;
			for (int i = 0; i < ru.length; i++) if (ru[i].equals(c)) idx = i;
			sb.append(idx >= 0 ? en[idx] : c);
		}
		return sb.toString();
	}

	private static int distance(String a, String b) {
		int[][] d = new int[a.length() + 1][b.length() + 1];
		for (int i = 0; i <= a.length(); i++) d[i][0] = i;
		for (int j = 0; j <= b.length(); j++) d[0][j] = j;
		for (int i = 1; i <= a.length(); i++) {
			for (int j = 1; j <= b.length(); j++) {
				int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
				d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
			}
		}
		return d[a.length()][b.length()];
	}
}
