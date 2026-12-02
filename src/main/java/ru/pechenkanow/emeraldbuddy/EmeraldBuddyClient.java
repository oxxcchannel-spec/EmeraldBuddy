package ru.pechenkanow.emeraldbuddy;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.event.client.player.ClientPlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

public final class EmeraldBuddyClient implements ClientModInitializer {
	public static final String MOD_ID = "emeraldbuddy";
	public static final Logger LOG = LoggerFactory.getLogger("EmeraldBuddy");

	private static EmeraldPet pet;
	private static boolean greeted;
	private static int patCooldown;

	private static KeyMapping keyInteract, keyPocket, keyStay, keyTalk, keyMenu;
	private static boolean openMenuNextTick;
	private static boolean licenseNotified;

	public static EmeraldPet pet() {
		return pet;
	}

	@Override
	public void onInitializeClient() {
		PetConfig.load();

		KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		keyInteract = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.emeraldbuddy.interact", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, cat));
		keyPocket = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.emeraldbuddy.pocket", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, cat));
		keyStay = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.emeraldbuddy.stay", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, cat));
		keyTalk = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.emeraldbuddy.talk", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, cat));
		keyMenu = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.emeraldbuddy.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, cat));

		ClientTickEvents.END_CLIENT_TICK.register(EmeraldBuddyClient::tick);
		LevelRenderEvents.COLLECT_SUBMITS.register(PetRenderer::render);
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Identifier.fromNamespaceAndPath(MOD_ID, "speech"), PetHud::render);

		// Сообщение в чат, начинающееся с @ — вопрос питомцу (на сервер не уходит).
		ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
			if (message.startsWith("@") && message.length() > 1 && License.isActive()) {
				String q = message.substring(1).strip();
				showQuestion(q);
				Brain.ask(q);
				return false;
			}
			return true;
		});

		// Скрываем служебные сообщения «питомец ↔ питомец».
		ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, type, time) -> {
			if (Friends.onMessage(message)) return false;
			if (License.isActive()) OtherVoices.onChat(message); // игрок рядом пишет «Изи, ...» в чат
			return true;
		});
		ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> !Friends.onMessage(message));

		// Для комментариев «Минус один!» и журнала.
		AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.isClientSide()) PetEvents.onAttack(entity);
			return InteractionResult.PASS;
		});
		ClientPlayerBlockBreakEvents.AFTER.register((level, player, pos, state) -> Journal.addBlock());

		ClientCommandRegistrationCallback.EVENT.register(EmeraldBuddyClient::registerCommands);
		LOG.info("Emerald Buddy загружен");
	}

	private static void tick(Minecraft mc) {
		if (mc.player == null || mc.level == null) {
			pet = null;
			greeted = false;
			licenseNotified = false;
			return;
		}
		// Без активации питомец не появляется.
		if (!License.isActive()) {
			pet = null;
			if (!licenseNotified) {
				licenseNotified = true;
				Compat.chat(mc.player, Component.literal("§a◆ Изумрудный питомец§7 не активирован. Введи ключ: §f/gemkey <ключ>"
						+ (License.lastError().isEmpty() || PetConfig.get().licenseKey.isBlank() ? "" : "\n§c" + License.lastError())));
			}
			return;
		}
		if (pet == null) {
			pet = new EmeraldPet();
			AiConnector.connectInBackground(); // сам ищет ИИ при входе в мир
			Tts.prepareAsync();                // заранее качает голос, если его ещё нет
		}
		pet.tick(mc);
		Talker.tick(mc);
		PetEvents.tick(mc, pet);
		Mood.tick(mc);
		Reminders.tick(mc);
		OreFinder.tick(mc);
		Journal.tick(mc);
		MiniGames.tick(mc);
		Friends.tick(mc);
		Emotion.tick(mc);
		Surroundings.tick(mc);
		Conversation.tick(mc);
		PlayerWatcher.tick(mc);
		OtherVoices.tick(mc);

		if (openMenuNextTick) {
			openMenuNextTick = false;
			mc.gui.setScreen(new SettingsScreen(SettingsScreen.Tab.OUTFIT));
		}
		while (keyMenu.consumeClick()) mc.gui.setScreen(new SettingsScreen(SettingsScreen.Tab.OUTFIT));

		if (!greeted && pet.age > 40) {
			greeted = true;
			Talker.sayAuto("hello");
		}

		boolean sneaking = mc.player.isShiftKeyDown();
		while (keyInteract.consumeClick()) pet.interact(mc.player, sneaking);
		while (keyPocket.consumeClick()) pet.togglePocket(mc.player);
		while (keyStay.consumeClick()) pet.toggleStay();
		SpeechInput.update(mc.gui.screen() == null && keyTalk.isDown());

		// Погладить: Shift + ПКМ пустой рукой, глядя на питомца (тот же жест, что в Pat The Mobs).
		if (patCooldown > 0) patCooldown--;
		if (patCooldown == 0 && mc.gui.screen() == null && sneaking && mc.options.keyUse.isDown()
				&& mc.player.getMainHandItem().isEmpty()) {
			boolean onShoulderLookingAt = pet.mode == EmeraldPet.Mode.SHOULDER && isLookingAtShoulder(mc);
			if (pet.isLookedAt(mc.player, 4.0) || onShoulderLookingAt) {
				patCooldown = 12;
				mc.player.swing(InteractionHand.MAIN_HAND);
				pet.pat();
			}
		}
	}

	/** Смотрит ли игрок влево-вниз на своё плечо (для поглаживания сидящего на плече). */
	private static boolean isLookingAtShoulder(Minecraft mc) {
		float yawDiff = net.minecraft.util.Mth.wrapDegrees(mc.player.getYHeadRot() - mc.player.yBodyRot);
		return mc.player.getXRot() > 20 && yawDiff < -35;
	}

	public static void showQuestion(String q) {
		Talker.markUserSpoke();
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null && PetConfig.get().chatLog) {
			Compat.chat(mc.player, Component.literal("§7Ты → " + PetConfig.get().name + ": " + q));
		}
	}

	// ================================================================== /gem

	private static void registerCommands(CommandDispatcher<FabricClientCommandSource> d, CommandBuildContext build) {
		// Активация — доступна всегда.
		for (String name : new String[]{"gemkey", "emeraldkey"}) {
			d.register(ClientCommands.literal(name)
					.executes(c -> {
						License.Info i = License.info();
						c.getSource().sendFeedback(Component.literal(i == null
								? "§7Мод не активирован. Введи: §f/" + name + " <ключ>"
								: "§aАктивирован§7 для: §f" + ("*".equals(i.nick()) ? "любого игрока" : i.nick())
								+ "§7, срок: §f" + ("never".equals(i.expires()) ? "бессрочно" : "до " + i.expires())));
						return 1;
					})
					.then(ClientCommands.argument("key", StringArgumentType.greedyString()).executes(c -> {
						c.getSource().sendFeedback(Component.literal(License.activate(StringArgumentType.getString(c, "key"))));
						licenseNotified = false;
						return 1;
					})));
		}

		LiteralArgumentBuilder<FabricClientCommandSource> root = ClientCommands.literal("gem")
				.requires(src -> License.isActive())
				.executes(c -> help(c.getSource()));

		root.then(ClientCommands.literal("help").executes(c -> help(c.getSource())));
		root.then(ClientCommands.literal("face").then(ClientCommands.literal("flip").executes(c -> {
			PetConfig.get().faceFront = !PetConfig.get().faceFront;
			PetConfig.save();
			c.getSource().sendFeedback(Component.literal("§aМордочка перенесена на другую сторону"));
			return 1;
		})));

		root.then(ClientCommands.literal("ask").then(ClientCommands.argument("text", StringArgumentType.greedyString())
				.executes(c -> {
					String q = StringArgumentType.getString(c, "text");
					showQuestion(q);
					Brain.ask(q);
					return 1;
				})));

		root.then(ClientCommands.literal("name").then(ClientCommands.argument("name", StringArgumentType.greedyString())
				.executes(c -> {
					String n = StringArgumentType.getString(c, "name").strip();
					if (n.length() > 24) n = n.substring(0, 24);
					PetConfig.get().name = n;
					PetConfig.save();
					Talker.sayAuto("renamed");
					return 1;
				})));

		// Характер
		LiteralArgumentBuilder<FabricClientCommandSource> pers = ClientCommands.literal("personality")
				.executes(c -> {
					PetConfig cfg = PetConfig.get();
					StringBuilder sb = new StringBuilder("§aХарактер: §f" + cfg.personality().title + "§7. Варианты: ");
					for (Personality p : Personality.values()) sb.append(p.id).append(" (").append(p.title).append(") ");
					if (cfg.personality() == Personality.CUSTOM) sb.append("\n§7Свой: §f").append(cfg.customPersonality);
					c.getSource().sendFeedback(Component.literal(sb.toString()));
					return 1;
				});
		for (Personality p : Personality.values()) {
			if (p == Personality.CUSTOM) continue;
			pers.then(ClientCommands.literal(p.id).executes(c -> setPersonality(p, null)));
		}
		pers.then(ClientCommands.literal("custom").then(ClientCommands.argument("description", StringArgumentType.greedyString())
				.executes(c -> setPersonality(Personality.CUSTOM, StringArgumentType.getString(c, "description")))));
		root.then(pers);

		// Наряды и аксессуары
		LiteralArgumentBuilder<FabricClientCommandSource> outfit = ClientCommands.literal("outfit")
				.executes(c -> showOutfit(c.getSource()))
				.then(ClientCommands.literal("hand").executes(c -> fromHand(c.getSource(), Accessories.Slot.HAT)))
				.then(ClientCommands.literal("none").executes(c -> {
					for (Accessories.Slot s : Accessories.Slot.values()) Accessories.set(s, "");
					PetConfig.get().glint = false;
					PetConfig.get().trail = "none";
					PetConfig.save();
					return outfitChanged(true);
				}))
				.then(ClientCommands.literal("random").executes(c -> {
					Accessories.randomize();
					return outfitChanged(false);
				}))
				.then(ClientCommands.literal("glint")
						.then(ClientCommands.literal("on").executes(c -> setGlint(true)))
						.then(ClientCommands.literal("off").executes(c -> setGlint(false))));
		LiteralArgumentBuilder<FabricClientCommandSource> trail = ClientCommands.literal("trail");
		for (String t : Accessories.TRAILS) {
			trail.then(ClientCommands.literal(t).executes(c -> {
				PetConfig.get().trail = t;
				PetConfig.save();
				return outfitChanged("none".equals(t));
			}));
		}
		outfit.then(trail);
		outfit.then(slotCommand("hat", Accessories.Slot.HAT, build));
		outfit.then(slotCommand("hold", Accessories.Slot.HOLD, build));
		outfit.then(slotCommand("back", Accessories.Slot.BACK, build));
		// Совместимость со старыми командами: /gem outfit crown и т.п. = шапка
		for (Map.Entry<String, String> e : Accessories.HATS.entrySet()) {
			outfit.then(ClientCommands.literal(e.getKey()).executes(c -> setSlot(Accessories.Slot.HAT, e.getValue())));
		}
		root.then(outfit);

		root.then(ClientCommands.literal("call").executes(c -> {
			if (pet != null) pet.callToPlayer(c.getSource().getPlayer());
			Talker.sayAuto("follow");
			return 1;
		}));

		root.then(ClientCommands.literal("sounds")
				.then(ClientCommands.literal("mix").executes(c -> setSounds("mix")))
				.then(ClientCommands.literal("xp").executes(c -> setSounds("xp")))
				.then(ClientCommands.literal("ore").executes(c -> setSounds("ore")))
				.then(ClientCommands.literal("off").executes(c -> setSounds("off"))));

		// Дублирование в чат
		for (String alias : new String[]{"chat", "chatlog"}) {
			root.then(ClientCommands.literal(alias)
					.executes(c -> toggle(c.getSource(), PetConfig.get().chatLog ? "Реплики больше НЕ дублируются в чат" : "Реплики дублируются в чат",
							() -> PetConfig.get().chatLog = !PetConfig.get().chatLog))
					.then(ClientCommands.literal("on").executes(c -> toggle(c.getSource(), "Реплики дублируются в чат", () -> PetConfig.get().chatLog = true)))
					.then(ClientCommands.literal("off").executes(c -> toggle(c.getSource(), "Реплики больше НЕ дублируются в чат", () -> PetConfig.get().chatLog = false))));
		}

		root.then(ClientCommands.literal("events")
				.then(ClientCommands.literal("on").executes(c -> toggle(c.getSource(), "Реакции на события включены", () -> PetConfig.get().events = true)))
				.then(ClientCommands.literal("off").executes(c -> toggle(c.getSource(), "Реакции на события выключены", () -> PetConfig.get().events = false))));

		// Меню
		root.then(ClientCommands.literal("menu").executes(c -> {
			openMenuNextTick = true; // чат закроется после команды — откроем меню на следующем тике
			return 1;
		}));

		// Микрофон и распознавание
		root.then(ClientCommands.literal("mic")
				.executes(c -> {
					PetConfig cfg = PetConfig.get();
					c.getSource().sendFeedback(Component.literal("§aМикрофон: §f" + (cfg.micDevice.isBlank() ? "по умолчанию" : cfg.micDevice)
							+ "§7 | режим §f" + cfg.micMode + "§7 | усиление §f" + Math.round(cfg.micGain * 100) + "%"
							+ "§7 | распознавание §f" + cfg.sttEngine + (cfg.sttEngine.equals("whisper") ? " (" + cfg.whisperModel + ")" : "")
							+ "\n§7Состояние: §f" + SpeechInput.state() + " " + SpeechInput.status()));
					return 1;
				})
				.then(ClientCommands.literal("list").executes(c -> {
					var list = AudioCapture.devices();
					StringBuilder sb = new StringBuilder("§aМикрофоны (выбор: /gem mic set <номер>):\n§f0 — по умолчанию");
					for (int i = 0; i < list.size(); i++) sb.append("\n§f").append(i + 1).append(" — ").append(list.get(i));
					c.getSource().sendFeedback(Component.literal(sb.toString()));
					return 1;
				}))
				.then(ClientCommands.literal("set").then(ClientCommands.argument("number", IntegerArgumentType.integer(0, 50)).executes(c -> {
					int n = IntegerArgumentType.getInteger(c, "number");
					var list = AudioCapture.devices();
					if (n > list.size()) {
						c.getSource().sendError(Component.literal("Нет такого номера. Смотри /gem mic list"));
						return 0;
					}
					PetConfig.get().micDevice = n == 0 ? "" : list.get(n - 1);
					PetConfig.save();
					SpeechInput.reset();
					c.getSource().sendFeedback(Component.literal("§aМикрофон: §f" + (n == 0 ? "по умолчанию" : list.get(n - 1))));
					return 1;
				})))
				.then(ClientCommands.literal("gain").then(ClientCommands.argument("percent", IntegerArgumentType.integer(30, 600))
						.executes(c -> toggle(c.getSource(), "Усиление микрофона сохранено",
								() -> PetConfig.get().micGain = IntegerArgumentType.getInteger(c, "percent") / 100f))))
				.then(ClientCommands.literal("mode")
						.then(ClientCommands.literal("push").executes(c -> toggle(c.getSource(), "Режим: держи V и говори", () -> PetConfig.get().micMode = "push")))
						.then(ClientCommands.literal("toggle").executes(c -> toggle(c.getSource(), "Режим: нажми V, скажи, нажми V", () -> PetConfig.get().micMode = "toggle")))
						.then(ClientCommands.literal("wake").executes(c -> toggle(c.getSource(), "Режим: всегда слушаю, позови по имени", () -> PetConfig.get().micMode = "wake"))))
				.then(ClientCommands.literal("engine")
						.then(ClientCommands.literal("whisper").executes(c -> {
							SpeechInput.reset();
							return toggle(c.getSource(), "Распознавание: Whisper (точное)", () -> PetConfig.get().sttEngine = "whisper");
						}))
						.then(ClientCommands.literal("vosk").executes(c -> {
							SpeechInput.reset();
							return toggle(c.getSource(), "Распознавание: Vosk (быстрое)", () -> PetConfig.get().sttEngine = "vosk");
						})))
				.then(ClientCommands.literal("model")
						.then(ClientCommands.literal("base").executes(c -> setWhisper(c.getSource(), "base")))
						.then(ClientCommands.literal("small").executes(c -> setWhisper(c.getSource(), "small")))
						.then(ClientCommands.literal("turbo").executes(c -> setWhisper(c.getSource(), "turbo"))))
				.then(ClientCommands.literal("test").executes(c -> {
					SpeechInput.test();
					return 1;
				}))
				.then(ClientCommands.literal("setup").executes(c -> {
					SpeechInput.prepare();
					return 1;
				}))
				.then(ClientCommands.literal("on").executes(c -> toggle(c.getSource(), "Голосовой ввод включён", () -> PetConfig.get().voiceEnabled = true)))
				.then(ClientCommands.literal("off").executes(c -> toggle(c.getSource(), "Голосовой ввод выключен", () -> PetConfig.get().voiceEnabled = false))));

		// Голос питомца
		root.then(ClientCommands.literal("tts")
				.executes(c -> {
					c.getSource().sendFeedback(Component.literal("§aГолос питомца: §f" + Tts.status()));
					return 1;
				})
				.then(ClientCommands.literal("on").executes(c -> {
					Tts.reset();
					return toggle(c.getSource(), "Питомец говорит голосом", () -> PetConfig.get().tts = true);
				}))
				.then(ClientCommands.literal("off").executes(c -> {
					Tts.stop();
					return toggle(c.getSource(), "Голос выключен — снова звуки опыта", () -> PetConfig.get().tts = false);
				}))
				.then(ClientCommands.literal("engine")
						.then(ClientCommands.literal("piper").executes(c -> setTts(c.getSource(), () -> PetConfig.get().ttsEngine = "piper", "Голос: нейросеть Piper")))
						.then(ClientCommands.literal("windows").executes(c -> setTts(c.getSource(), () -> PetConfig.get().ttsEngine = "windows", "Голос: системный Windows"))))
				.then(ClientCommands.literal("voice")
						.then(ClientCommands.literal("irina").executes(c -> setTts(c.getSource(), () -> PetConfig.get().ttsVoice = "irina", "Голос: Ирина")))
						.then(ClientCommands.literal("dmitri").executes(c -> setTts(c.getSource(), () -> PetConfig.get().ttsVoice = "dmitri", "Голос: Дмитрий")))
						.then(ClientCommands.literal("denis").executes(c -> setTts(c.getSource(), () -> PetConfig.get().ttsVoice = "denis", "Голос: Денис")))
						.then(ClientCommands.literal("ruslan").executes(c -> setTts(c.getSource(), () -> PetConfig.get().ttsVoice = "ruslan", "Голос: Руслан"))))
				.then(ClientCommands.literal("pitch").then(ClientCommands.argument("percent", IntegerArgumentType.integer(80, 140))
						.executes(c -> toggle(c.getSource(), "Высота голоса сохранена", () -> PetConfig.get().ttsPitch = IntegerArgumentType.getInteger(c, "percent") / 100f))))
				.then(ClientCommands.literal("speed").then(ClientCommands.argument("percent", IntegerArgumentType.integer(60, 160))
						.executes(c -> setTts(c.getSource(), () -> PetConfig.get().ttsSpeed = IntegerArgumentType.getInteger(c, "percent") / 100f, "Скорость речи сохранена"))))
				.then(ClientCommands.literal("volume").then(ClientCommands.argument("percent", IntegerArgumentType.integer(1, 100))
						.executes(c -> toggle(c.getSource(), "Громкость голоса сохранена",
								() -> PetConfig.get().ttsVolume = IntegerArgumentType.getInteger(c, "percent") / 100f))))
				.then(ClientCommands.literal("test").executes(c -> {
					Tts.reset();
					return say("Привет! Я " + PetConfig.get().name + ". Так звучит мой голос!");
				})));

		// Папка для больших файлов (если на диске C: мало места)
		root.then(ClientCommands.literal("data").then(ClientCommands.argument("path", StringArgumentType.greedyString()).executes(c -> {
			PetConfig.get().dataPath = StringArgumentType.getString(c, "path").strip().replace("\"", "");
			PetConfig.save();
			Tts.reset();
			SpeechInput.reset();
			c.getSource().sendFeedback(Component.literal("§aМодели будут храниться в: §f" + PetConfig.dataDir()));
			return 1;
		})));

		// Разговор
		root.then(ClientCommands.literal("talk").executes(c -> {
			Conversation.start();
			return 1;
		}));

		// ИИ
		root.then(ClientCommands.literal("ai")
				.executes(c -> {
					c.getSource().sendFeedback(Component.literal("§aИИ: §f" + AiConnector.statusText()
							+ "\n§7Режим: §f" + PetConfig.get().aiMode + "§7, онлайн разрешён: §f" + (PetConfig.get().aiAllowOnline ? "да" : "нет")));
					return 1;
				})
				.then(ClientCommands.literal("auto").executes(c -> aiMode(c.getSource(), "auto")))
				.then(ClientCommands.literal("deepseek")
						.executes(c -> aiMode(c.getSource(), "deepseek"))
						.then(ClientCommands.literal("key").then(ClientCommands.argument("key", StringArgumentType.greedyString()).executes(c -> {
							PetConfig.get().deepseekKey = StringArgumentType.getString(c, "key").strip();
							return aiMode(c.getSource(), "deepseek");
						})))
						.then(ClientCommands.literal("model").then(ClientCommands.argument("model", StringArgumentType.greedyString()).executes(c -> {
							PetConfig.get().deepseekModel = StringArgumentType.getString(c, "model").strip();
							return aiMode(c.getSource(), "deepseek");
						})))
						.then(ClientCommands.literal("off").executes(c -> {
							PetConfig.get().deepseekKey = "";
							return aiMode(c.getSource(), "auto");
						})))
				.then(ClientCommands.literal("off").executes(c -> aiMode(c.getSource(), "off")))
				.then(ClientCommands.literal("reconnect").executes(c -> aiMode(c.getSource(), PetConfig.get().aiMode)))
				.then(ClientCommands.literal("online")
						.then(ClientCommands.literal("on").executes(c -> {
							PetConfig.get().aiAllowOnline = true;
							return aiMode(c.getSource(), PetConfig.get().aiMode);
						}))
						.then(ClientCommands.literal("off").executes(c -> {
							PetConfig.get().aiAllowOnline = false;
							return aiMode(c.getSource(), PetConfig.get().aiMode);
						})))
				.then(ClientCommands.literal("url").then(ClientCommands.argument("url", StringArgumentType.greedyString())
						.executes(c -> {
							PetConfig.get().aiUrl = StringArgumentType.getString(c, "url").strip();
							return aiMode(c.getSource(), "manual");
						})))
				.then(ClientCommands.literal("model").then(ClientCommands.argument("model", StringArgumentType.greedyString())
						.executes(c -> {
							PetConfig.get().aiModel = StringArgumentType.getString(c, "model").strip();
							return aiMode(c.getSource(), "manual");
						})))
				.then(ClientCommands.literal("key").then(ClientCommands.argument("key", StringArgumentType.greedyString())
						.executes(c -> toggle(c.getSource(), "Ключ сохранён в config/emeraldbuddy.json", () -> PetConfig.get().aiKey = StringArgumentType.getString(c, "key").strip()))))
				.then(ClientCommands.literal("forget").executes(c -> {
					Brain.clearHistory();
					c.getSource().sendFeedback(Component.literal("§aПамять разговора очищена"));
					return 1;
				})));

		// Места
		root.then(ClientCommands.literal("place")
				.executes(c -> {
					var names = Places.names();
					c.getSource().sendFeedback(Component.literal("§aМеста тут: §f" + (names.isEmpty() ? "нет" : String.join(", ", names))));
					return 1;
				})
				.then(ClientCommands.literal("add").then(ClientCommands.argument("name", StringArgumentType.greedyString())
						.executes(c -> say("Запомнил! Это место — «" + Places.remember(StringArgumentType.getString(c, "name")) + "»."))))
				.then(ClientCommands.literal("where").then(ClientCommands.argument("name", StringArgumentType.greedyString())
						.executes(c -> {
							String w = Places.where(StringArgumentType.getString(c, "name"));
							return say(w == null ? "Я такого места не помню." : w);
						})))
				.then(ClientCommands.literal("remove").then(ClientCommands.argument("name", StringArgumentType.greedyString())
						.executes(c -> say(Places.forget(StringArgumentType.getString(c, "name")) ? "Забыл это место." : "Я такого места не помню.")))));

		// Напоминания: /gem remind 10 вытащить печку
		root.then(ClientCommands.literal("remind").then(ClientCommands.argument("minutes", IntegerArgumentType.integer(1, 600))
				.then(ClientCommands.argument("text", StringArgumentType.greedyString()).executes(c -> {
					int min = IntegerArgumentType.getInteger(c, "minutes");
					String text = StringArgumentType.getString(c, "text");
					Reminders.add(min * 60L, text);
					return say("Хорошо! Напомню через " + min + " мин: " + text);
				}))));

		root.then(ClientCommands.literal("find").then(ClientCommands.argument("ore", StringArgumentType.greedyString())
				.executes(c -> {
					String r = OreFinder.tryParse("найди " + StringArgumentType.getString(c, "ore"));
					return say(r == null ? "Я ищу: алмаз, изумруд, железо, уголь, золото, медь, редстоун, лазурит, кварц, обломки." : r);
				})));

		root.then(ClientCommands.literal("journal").executes(c -> say(Journal.report(false))));

		root.then(ClientCommands.literal("game")
				.then(ClientCommands.literal("hide").executes(c -> say(MiniGames.handle("прятки"))))
				.then(ClientCommands.literal("number").executes(c -> say(MiniGames.handle("угадай число"))))
				.then(ClientCommands.literal("riddle").executes(c -> say(MiniGames.handle("загадка"))))
				.then(ClientCommands.literal("stop").executes(c -> say(MiniGames.handle("сдаюсь")))));

		root.then(ClientCommands.literal("mood").executes(c -> {
			PetConfig cfg = PetConfig.get();
			c.getSource().sendFeedback(Component.literal("§a" + cfg.name + ": §f" + Mood.describe()
					+ "§7 (настроение " + cfg.mood + "/100, голод " + cfg.hunger + "/100, погладили " + cfg.pats + ", тонул " + cfg.drownings + ")"
					+ "\n§7Характер меняется сам: §f" + (cfg.evolvingPersonality ? "да" : "нет")));
			return 1;
		}).then(ClientCommands.literal("evolve")
				.then(ClientCommands.literal("on").executes(c -> toggle(c.getSource(), "Характер будет меняться от обращения", () -> PetConfig.get().evolvingPersonality = true)))
				.then(ClientCommands.literal("off").executes(c -> toggle(c.getSource(), "Характер больше не меняется сам", () -> PetConfig.get().evolvingPersonality = false)))));

		root.then(ClientCommands.literal("friends")
				.executes(c -> {
					var k = Friends.known();
					c.getSource().sendFeedback(Component.literal("§aДрузья питомца: §f" + (k.isEmpty() ? "пока никого" : k.toString())
							+ "§7. Знакомства: §f" + (PetConfig.get().friends ? "вкл" : "выкл")));
					return 1;
				})
				.then(ClientCommands.literal("on").executes(c -> toggle(c.getSource(), "Питомец будет знакомиться с питомцами других игроков", () -> PetConfig.get().friends = true)))
				.then(ClientCommands.literal("off").executes(c -> toggle(c.getSource(), "Знакомства выключены", () -> PetConfig.get().friends = false))));

		root.then(ClientCommands.literal("tts")
				.executes(c -> {
					c.getSource().sendFeedback(Component.literal("§aГолос питомца: §f" + Tts.status()));
					return 1;
				})
				.then(ClientCommands.literal("on").executes(c -> {
					Tts.reset();
					return toggle(c.getSource(), "Питомец говорит голосом", () -> PetConfig.get().tts = true);
				}))
				.then(ClientCommands.literal("off").executes(c -> {
					Tts.stop();
					return toggle(c.getSource(), "Голос выключен — снова звуки опыта", () -> PetConfig.get().tts = false);
				}))
				.then(ClientCommands.literal("volume").then(ClientCommands.argument("percent", IntegerArgumentType.integer(1, 100))
						.executes(c -> toggle(c.getSource(), "Громкость голоса сохранена",
								() -> PetConfig.get().ttsVolume = IntegerArgumentType.getInteger(c, "percent") / 100f)))));

		root.then(ClientCommands.literal("reload").executes(c -> {
			PetConfig.load();
			AiConnector.reconnect();
			c.getSource().sendFeedback(Component.literal("§aКонфиг перечитан"));
			return 1;
		}));

		LiteralCommandNode<FabricClientCommandSource> node = d.register(root);
		d.register(ClientCommands.literal("emerald").requires(src -> License.isActive()).executes(c -> help(c.getSource())).redirect(node));

		// Перевернуть мордочку на другую сторону.
		d.register(ClientCommands.literal("gemface").requires(src -> License.isActive()).executes(c -> {
			PetConfig.get().faceFront = !PetConfig.get().faceFront;
			PetConfig.save();
			c.getSource().sendFeedback(Component.literal("§aМордочка перенесена на другую сторону"));
			return 1;
		}));
	}

	private static int setWhisper(FabricClientCommandSource src, String model) {
		PetConfig.get().whisperModel = model;
		PetConfig.get().sttEngine = "whisper";
		PetConfig.save();
		SpeechInput.reset();
		src.sendFeedback(Component.literal("§aМодель Whisper: §f" + model + "§7 (скачается при следующем нажатии V)"));
		return 1;
	}

	private static int setTts(FabricClientCommandSource src, Runnable change, String msg) {
		change.run();
		PetConfig.save();
		Tts.reset();
		Tts.prepareAsync();
		src.sendFeedback(Component.literal("§a" + msg));
		return 1;
	}

	/** Отклик на смену наряда (используется и из меню). */
	public static void outfitFeedback(boolean removed) {
		outfitChanged(removed);
	}

	private static int say(String text) {
		if (text != null) Talker.say(text);
		return 1;
	}

	private static LiteralArgumentBuilder<FabricClientCommandSource> slotCommand(String name, Accessories.Slot slot, CommandBuildContext build) {
		LiteralArgumentBuilder<FabricClientCommandSource> b = ClientCommands.literal(name)
				.then(ClientCommands.literal("take").executes(c -> fromHand(c.getSource(), slot)))
				.then(ClientCommands.literal("none").executes(c -> setSlot(slot, "")))
				.then(ClientCommands.literal("item").then(ClientCommands.argument("item", ItemArgument.item(build))
						.executes(c -> setSlot(slot, BuiltInRegistries.ITEM.getKey(Compat.item(ItemArgument.getItem(c, "item"))).toString()))));
		for (Map.Entry<String, String> e : Accessories.presets(slot).entrySet()) {
			b.then(ClientCommands.literal(e.getKey()).executes(c -> setSlot(slot, e.getValue())));
		}
		return b;
	}

	private static int help(FabricClientCommandSource src) {
		String n = PetConfig.get().name;
		src.sendFeedback(Component.literal(
				"§a◆ " + n + " — изумрудный питомец\n"
				+ "§eG§7 — на плечо / поставить / вытащить из воды (§eShift+G§7 — просто подобрать)\n"
				+ "§eH§7 — в карман / достать   §eJ§7 — сидеть / за мной   §eV§7 — зажми и говори\n"
				+ "§eShift+ПКМ§7 пустой рукой по питомцу — погладить   §eK§7 — меню (наряды, голос, микрофон)\n"
				+ "§7В чате: §f@вопрос§7 — спросить (на сервер не отправляется)\n"
				+ "§f/gem ask, name, personality, call, sounds, events on|off, chat on|off\n"
				+ "§f/gem outfit§7 — аксессуары: §fhat|hold|back <вид>|take|none§7, §fglint on|off§7, §ftrail <вид>§7, §frandom§7, §fnone\n"
				+ "§f/gem ai§7 — статус ИИ, §fauto|off|reconnect|online on|off|url|model|key\n"
				+ "§f/gem place add|where|remove <имя>§7, §f/gem remind <мин> <текст>§7, §f/gem find <руда>\n"
				+ "§f/gem game hide|number|riddle|stop§7, §f/gem journal§7, §f/gem mood§7, §f/gem friends on|off§7, §f/gem talk\n"
				+ "§f/gem mic list|set|gain|mode|engine|model|test§7, §f/gem tts engine|voice|pitch|speed|volume|test§7, §f/gem data <папка>§7, §f/gem menu\n"
				+ "§7Или просто скажи: «запомни, тут база», «где база», «напомни через 5 минут ...», «найди железо», «как сделать наковальню», «давай в прятки»"));
		return 1;
	}

	private static int showOutfit(FabricClientCommandSource src) {
		PetConfig c = PetConfig.get();
		src.sendFeedback(Component.literal("§aНаряд: §7шапка §f" + dash(c.hat) + "§7, в лапке §f" + dash(c.hold)
				+ "§7, на спине §f" + dash(c.back) + "§7, блеск §f" + (c.glint ? "да" : "нет") + "§7, след §f" + c.trail
				+ "\n§7Шапки: §f" + String.join(", ", Accessories.HATS.keySet())
				+ "\n§7В лапку: §f" + String.join(", ", Accessories.HOLDS.keySet())
				+ "\n§7На спину: §f" + String.join(", ", Accessories.BACKS.keySet())
				+ "\n§7След: §f" + String.join(", ", Accessories.TRAILS)));
		return 1;
	}

	private static String dash(String s) {
		return s == null || s.isBlank() ? "—" : s.replace("minecraft:", "");
	}

	private static int fromHand(FabricClientCommandSource src, Accessories.Slot slot) {
		ItemStack s = src.getPlayer().getMainHandItem();
		if (s.isEmpty()) {
			src.sendError(Component.literal("Возьми предмет в руку — он станет аксессуаром."));
			return 0;
		}
		return setSlot(slot, BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
	}

	private static int setSlot(Accessories.Slot slot, String id) {
		Accessories.set(slot, id);
		return outfitChanged(id.isEmpty());
	}

	private static int setGlint(boolean on) {
		PetConfig.get().glint = on;
		PetConfig.save();
		return outfitChanged(!on);
	}

	private static int outfitChanged(boolean removed) {
		Talker.sayAuto(removed ? "outfit_off" : "outfit");
		Minecraft mc = Minecraft.getInstance();
		if (pet != null && mc.level != null) {
			Sfx.happy(mc.level, pet.soundPos());
			pet.sparkle(mc.level, ParticleTypes.HAPPY_VILLAGER);
		}
		return 1;
	}

	private static int aiMode(FabricClientCommandSource src, String mode) {
		PetConfig.get().aiMode = mode;
		PetConfig.save();
		AiConnector.reconnect();
		src.sendFeedback(Component.literal("§aИИ: режим " + mode + ", ищу подключение..."));
		return 1;
	}

	private static int setPersonality(Personality p, String custom) {
		PetConfig cfg = PetConfig.get();
		cfg.personality = p.id;
		if (custom != null) cfg.customPersonality = custom.strip();
		PetConfig.save();
		Brain.clearHistory();
		Talker.sayAuto("personality");
		return 1;
	}

	private static int setSounds(String mode) {
		PetConfig.get().talkSounds = mode;
		PetConfig.save();
		Talker.say("Вот так я теперь звучу!");
		return 1;
	}

	private static int toggle(FabricClientCommandSource src, String msg, Runnable change) {
		change.run();
		PetConfig.save();
		src.sendFeedback(Component.literal("§a" + msg));
		return 1;
	}
}
