package ru.pechenkanow.emeraldbuddy.compat;

import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import ru.pechenkanow.emeraldbuddy.OtherVoices;

/**
 * Подключается, только если установлен Simple Voice Chat (точка входа "voicechat" в fabric.mod.json).
 * Без него этот класс никогда не загружается.
 */
public final class VoiceChatPlugin implements VoicechatPlugin {
	@Override
	public String getPluginId() {
		return "emeraldbuddy";
	}

	@Override
	public void registerEvents(EventRegistration registration) {
		registration.registerEvent(ClientReceiveSoundEvent.EntitySound.class, e -> {
			try {
				OtherVoices.feed(e.getEntityId(), e.getRawAudio());
			} catch (Throwable ignored) {
				// никогда не мешаем голосовому чату
			}
		});
	}
}
