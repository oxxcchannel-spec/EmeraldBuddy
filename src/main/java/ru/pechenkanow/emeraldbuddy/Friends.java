package ru.pechenkanow.emeraldbuddy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Питомцы разных игроков «знакомятся» и болтают.
 * Когда рядом другой игрок, мод тихо шлёт ему личное сообщение (/msg) со служебной меткой.
 * Если у него тоже стоит Emerald Buddy — его мод прячет это сообщение и отвечает так же.
 * У игроков без мода в чате просто появится одна короткая строчка — поэтому не чаще раза в 20 минут.
 */
public final class Friends {
	private static final String TAG = "◆EB|";
	/** игрок → когда последний раз «здоровались» (мс). */
	private static final Map<String, Long> LAST_HELLO = new HashMap<>();
	/** игрок → имя его питомца (кто ответил, у того точно есть мод). */
	private static final Map<String, String> KNOWN = new HashMap<>();
	private static int tickCounter;

	private Friends() {}

	public static void tick(Minecraft mc) {
		if (!PetConfig.get().friends || mc.player == null || mc.level == null || mc.getConnection() == null) return;
		if (++tickCounter % 100 != 0) return;
		long now = System.currentTimeMillis();
		for (Player other : mc.level.players()) {
			if (other == mc.player || other.distanceTo(mc.player) > 16) continue;
			String name = other.getName().getString();
			Long last = LAST_HELLO.get(name);
			if (last != null && now - last < 20 * 60_000) continue;
			LAST_HELLO.put(name, now);
			send(name, "hi");
			return; // по одному за раз
		}
	}

	private static void send(String player, String type) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer me = mc.player;
		if (me == null || mc.getConnection() == null) return;
		PetConfig c = PetConfig.get();
		String msg = TAG + type + "|" + me.getName().getString() + "|" + c.name.replace("|", "") + "|" + c.personality;
		mc.getConnection().sendCommand("msg " + player + " " + msg);
	}

	/** Вызывается для каждого входящего сообщения. true = скрыть его из чата. */
	public static boolean onMessage(Component message) {
		String text = message.getString();
		int i = text.indexOf(TAG);
		if (i < 0) return false;
		if (!PetConfig.get().friends) return true;
		String[] parts = text.substring(i + TAG.length()).split("\\|");
		if (parts.length < 3) return true;
		String type = parts[0], fromPlayer = parts[1], petName = parts[2].strip();
		LocalPlayer me = Minecraft.getInstance().player;
		if (me == null || fromPlayer.equals(me.getName().getString())) return true; // это наше же исходящее
		Minecraft.getInstance().execute(() -> meet(fromPlayer, petName, "hi".equals(type)));
		return true;
	}

	private static void meet(String player, String petName, boolean needReply) {
		boolean first = !KNOWN.containsKey(player);
		KNOWN.put(player, petName);
		if (needReply) {
			LAST_HELLO.put(player, System.currentTimeMillis());
			send(player, "hey");
		}
		String me = PetConfig.get().name;
		String[][] dialogs = {
				{"Эй, " + petName + "! Привет от " + me + "!", petName + " машет в ответ: «Привет-привет!»"},
				{petName + ", как там твой хозяин? Не роняет тебя в воду?", petName + " вздыхает: «Бывает...»"},
				{"О, " + petName + "! Давай меняться блёстками!", petName + " звенит от радости."},
				{petName + ", ты тоже не умеешь плавать?", petName + ": «Ни капельки!»"},
		};
		String[] d = first ? new String[]{"Смотри! У " + player + " тоже есть питомец — " + petName + "!", petName + " звенит: «Привет, " + me + "!»"}
				: dialogs[ThreadLocalRandom.current().nextInt(dialogs.length)];
		Talker.say(d[0] + " " + d[1]);
		EmeraldPet pet = EmeraldBuddyClient.pet();
		Minecraft mc = Minecraft.getInstance();
		if (pet != null && mc.level != null) Sfx.play(mc.level, pet.soundPos(), Sfx.CHIME, 0.7f, 1.4f);
		Mood.change(5);
	}

	public static Map<String, String> known() {
		return KNOWN;
	}
}
