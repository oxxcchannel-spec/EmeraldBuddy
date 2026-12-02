import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.LocalDate;
import java.util.Base64;

/**
 * Выпуск ключей активации для Emerald Buddy.
 *
 * Запуск (нужна Java 17+):
 *   java KeyGen.java <ник|*> [срок ГГГГ-ММ-ДД | never] [заметка]
 *
 * Примеры:
 *   java KeyGen.java Steve                 — бессрочный ключ для игрока Steve
 *   java KeyGen.java Steve 2027-06-01      — до 1 июня 2027
 *   java KeyGen.java * never тестовый      — для любого игрока (не раздавай такие!)
 *
 * Рядом должен лежать файл private.key. НИКОМУ ЕГО НЕ ОТПРАВЛЯЙ и не заливай на GitHub:
 * с ним кто угодно сможет делать ключи.
 */
public class KeyGen {
	public static void main(String[] args) throws Exception {
		if (args.length < 1) {
			System.out.println("Использование: java KeyGen.java <ник|*> [ГГГГ-ММ-ДД|never] [заметка]");
			return;
		}
		String nick = args[0].strip();
		String expires = args.length > 1 ? args[1].strip() : "never";
		if (!expires.equals("never")) LocalDate.parse(expires); // проверка формата даты
		String note = args.length > 2 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)).replace("|", "/") : "";

		Path keyFile = Path.of("private.key");
		if (!Files.exists(keyFile)) {
			System.out.println("Не найден private.key рядом с KeyGen.java");
			return;
		}
		byte[] der = Base64.getDecoder().decode(Files.readString(keyFile).strip());
		PrivateKey priv = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(der));

		byte[] data = (nick + "|" + expires + "|" + note).getBytes(StandardCharsets.UTF_8);
		Signature s = Signature.getInstance("Ed25519");
		s.initSign(priv);
		s.update(data);
		String key = "EB1-" + Base64.getUrlEncoder().withoutPadding().encodeToString(data)
				+ "." + Base64.getUrlEncoder().withoutPadding().encodeToString(s.sign());

		System.out.println("Ключ для " + ("*".equals(nick) ? "ЛЮБОГО игрока" : nick)
				+ (expires.equals("never") ? ", бессрочно" : ", до " + expires) + ":");
		System.out.println();
		System.out.println(key);
		System.out.println();
		System.out.println("Игрок вводит в игре: /gemkey " + key);
	}
}
