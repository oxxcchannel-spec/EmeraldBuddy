package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.LocalDate;
import java.util.Base64;

/**
 * Активация мода по ключу.
 * Ключ: EB1-&lt;данные&gt;.&lt;подпись&gt;. Данные: «ник|срок|заметка» (ник «*» — для любого игрока, срок «never» — бессрочно).
 * Ключи подписываются секретным ключом автора (утилита KeyGen); в мод встроен только открытый ключ —
 * им можно проверить ключ, но нельзя создать новый.
 */
public final class License {
	private static final String PUBLIC_KEY = "MCowBQYDK2VwAyEAZxnJsSx/JI76Ml1mUWDXc3S8SPgLkXBL3OodCskwkJM=";

	public record Info(String nick, String expires, String note) {}

	private static String checkedKey;
	private static String checkedNick;
	private static Info cached;
	private static String lastError = "";

	private License() {}

	/** Активирован ли мод для текущего игрока. */
	public static boolean isActive() {
		Minecraft mc = Minecraft.getInstance();
		String nick = mc.player != null ? mc.player.getName().getString() : mc.getUser().getName();
		String key = PetConfig.get().licenseKey;
		if (key.equals(checkedKey) && nick.equals(checkedNick)) return cached != null;
		checkedKey = key;
		checkedNick = nick;
		cached = verify(key, nick);
		return cached != null;
	}

	public static Info info() {
		return isActive() ? cached : null;
	}

	public static String lastError() {
		return lastError;
	}

	/** Попытка активировать ключом. Возвращает текст для игрока. */
	public static String activate(String key) {
		Minecraft mc = Minecraft.getInstance();
		String nick = mc.player != null ? mc.player.getName().getString() : mc.getUser().getName();
		String k = key.strip();
		Info i = verify(k, nick);
		if (i == null) return "§cКлюч не подошёл: " + lastError;
		PetConfig.get().licenseKey = k;
		PetConfig.save();
		checkedKey = null; // перепроверить
		return "§aГотово! Изумрудный питомец активирован" + ("*".equals(i.nick) ? "" : " для " + i.nick)
				+ ("never".equals(i.expires) ? " навсегда." : " до " + i.expires + ".");
	}

	static Info verify(String key, String nick) {
		try {
			if (key == null || key.isBlank()) {
				lastError = "ключ не введён";
				return null;
			}
			String k = key.strip();
			if (!k.startsWith("EB1-") || !k.contains(".")) {
				lastError = "неверный формат (ключ начинается с EB1-)";
				return null;
			}
			String body = k.substring(4);
			int dot = body.lastIndexOf('.');
			byte[] data = Base64.getUrlDecoder().decode(body.substring(0, dot));
			byte[] sig = Base64.getUrlDecoder().decode(body.substring(dot + 1));
			PublicKey pub = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(PUBLIC_KEY)));
			Signature v = Signature.getInstance("Ed25519");
			v.initVerify(pub);
			v.update(data);
			if (!v.verify(sig)) {
				lastError = "ключ поддельный или повреждён";
				return null;
			}
			String[] p = new String(data, StandardCharsets.UTF_8).split("\\|", -1);
			Info info = new Info(p[0], p.length > 1 ? p[1] : "never", p.length > 2 ? p[2] : "");
			if (!"*".equals(info.nick) && !info.nick.equalsIgnoreCase(nick)) {
				lastError = "ключ выдан для игрока " + info.nick + ", а ты зашёл как " + nick;
				return null;
			}
			if (!"never".equals(info.expires) && LocalDate.now().isAfter(LocalDate.parse(info.expires))) {
				lastError = "срок ключа истёк " + info.expires;
				return null;
			}
			lastError = "";
			return info;
		} catch (Exception e) {
			lastError = "неверный ключ";
			return null;
		}
	}
}
