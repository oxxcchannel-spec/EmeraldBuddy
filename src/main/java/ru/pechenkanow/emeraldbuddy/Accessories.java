package ru.pechenkanow.emeraldbuddy;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Наборы аксессуаров: шапки, предмет «в лапке», вещь на спине, блеск и след из частиц. */
public final class Accessories {
	public enum Slot { HAT, HOLD, BACK }

	public static final Map<String, String> HATS = new LinkedHashMap<>();
	public static final Map<String, String> HOLDS = new LinkedHashMap<>();
	public static final Map<String, String> BACKS = new LinkedHashMap<>();
	public static final List<String> TRAILS = List.of("none", "sparkle", "heart", "flame", "note", "star", "snow");

	static {
		HATS.put("crown", "minecraft:golden_helmet");
		HATS.put("cap", "minecraft:leather_helmet");
		HATS.put("helmet", "minecraft:iron_helmet");
		HATS.put("diamond", "minecraft:diamond_helmet");
		HATS.put("netherite", "minecraft:netherite_helmet");
		HATS.put("turtle", "minecraft:turtle_helmet");
		HATS.put("pumpkin", "minecraft:carved_pumpkin");
		HATS.put("creeper", "minecraft:creeper_head");
		HATS.put("skull", "minecraft:skeleton_skull");
		HATS.put("zombie", "minecraft:zombie_head");
		HATS.put("piglin", "minecraft:piglin_head");
		HATS.put("dragon", "minecraft:dragon_head");
		HATS.put("flower", "minecraft:poppy");
		HATS.put("tulip", "minecraft:pink_tulip");
		HATS.put("mushroom", "minecraft:red_mushroom");

		HOLDS.put("sword", "minecraft:wooden_sword");
		HOLDS.put("diamond_sword", "minecraft:diamond_sword");
		HOLDS.put("pickaxe", "minecraft:golden_pickaxe");
		HOLDS.put("torch", "minecraft:torch");
		HOLDS.put("flower", "minecraft:dandelion");
		HOLDS.put("rod", "minecraft:fishing_rod");
		HOLDS.put("cookie", "minecraft:cookie");
		HOLDS.put("apple", "minecraft:golden_apple");
		HOLDS.put("book", "minecraft:book");
		HOLDS.put("compass", "minecraft:compass");
		HOLDS.put("bone", "minecraft:bone");

		BACKS.put("backpack", "minecraft:bundle");
		BACKS.put("chest", "minecraft:chest");
		BACKS.put("shield", "minecraft:shield");
		BACKS.put("elytra", "minecraft:elytra");
		BACKS.put("totem", "minecraft:totem_of_undying");
		BACKS.put("barrel", "minecraft:barrel");
	}

	/** Русские названия (по id предмета). */
	public static final Map<String, String> LABELS = new java.util.HashMap<>();
	/** Иконка для меню (текстура предмета/блока), если есть. */
	public static final Map<String, String> ICONS = new java.util.HashMap<>();
	public static final Map<String, String> TRAIL_LABELS = new LinkedHashMap<>();

	static {
		label("minecraft:golden_helmet", "Корона", "item/golden_helmet");
		label("minecraft:leather_helmet", "Кепка", "item/leather_helmet");
		label("minecraft:iron_helmet", "Шлем", "item/iron_helmet");
		label("minecraft:diamond_helmet", "Алмазный шлем", "item/diamond_helmet");
		label("minecraft:netherite_helmet", "Незеритовый шлем", "item/netherite_helmet");
		label("minecraft:turtle_helmet", "Панцирь черепахи", "item/turtle_helmet");
		label("minecraft:carved_pumpkin", "Тыква", "block/carved_pumpkin");
		label("minecraft:creeper_head", "Голова крипера", null);
		label("minecraft:skeleton_skull", "Череп", null);
		label("minecraft:zombie_head", "Голова зомби", null);
		label("minecraft:piglin_head", "Голова пиглина", null);
		label("minecraft:dragon_head", "Голова дракона", null);
		label("minecraft:poppy", "Мак", "block/poppy");
		label("minecraft:pink_tulip", "Тюльпан", "block/pink_tulip");
		label("minecraft:red_mushroom", "Грибочек", "block/red_mushroom");
		label("minecraft:wooden_sword", "Деревянный меч", "item/wooden_sword");
		label("minecraft:diamond_sword", "Алмазный меч", "item/diamond_sword");
		label("minecraft:golden_pickaxe", "Золотая кирка", "item/golden_pickaxe");
		label("minecraft:torch", "Факел", "block/torch");
		label("minecraft:dandelion", "Одуванчик", "block/dandelion");
		label("minecraft:fishing_rod", "Удочка", "item/fishing_rod");
		label("minecraft:cookie", "Печенька", "item/cookie");
		label("minecraft:golden_apple", "Золотое яблоко", "item/golden_apple");
		label("minecraft:book", "Книга", "item/book");
		label("minecraft:compass", "Компас", "item/compass_00");
		label("minecraft:bone", "Кость", "item/bone");
		label("minecraft:bundle", "Рюкзак", "item/bundle");
		label("minecraft:chest", "Сундук", null);
		label("minecraft:shield", "Щит", null);
		label("minecraft:elytra", "Элитры", "item/elytra");
		label("minecraft:totem_of_undying", "Тотем", "item/totem_of_undying");
		label("minecraft:barrel", "Бочка", "block/barrel_side");
		TRAIL_LABELS.put("none", "Без следа");
		TRAIL_LABELS.put("sparkle", "Искорки");
		TRAIL_LABELS.put("heart", "Сердечки");
		TRAIL_LABELS.put("flame", "Огоньки");
		TRAIL_LABELS.put("note", "Ноты");
		TRAIL_LABELS.put("star", "Звёздочки");
		TRAIL_LABELS.put("snow", "Снежинки");
	}

	private static void label(String id, String ru, String icon) {
		LABELS.put(id, ru);
		if (icon != null) ICONS.put(id, icon);
	}

	public static String label(String id) {
		if (id == null || id.isBlank()) return "нет";
		return LABELS.getOrDefault(id, id.replace("minecraft:", ""));
	}

	private static final Map<String, ItemStack> CACHE = new java.util.HashMap<>();

	private Accessories() {}

	public static Map<String, String> presets(Slot slot) {
		return switch (slot) {
			case HAT -> HATS;
			case HOLD -> HOLDS;
			case BACK -> BACKS;
		};
	}

	public static String get(Slot slot) {
		PetConfig c = PetConfig.get();
		return switch (slot) {
			case HAT -> c.hat;
			case HOLD -> c.hold;
			case BACK -> c.back;
		};
	}

	public static void set(Slot slot, String itemId) {
		PetConfig c = PetConfig.get();
		switch (slot) {
			case HAT -> c.hat = itemId;
			case HOLD -> c.hold = itemId;
			case BACK -> c.back = itemId;
		}
		PetConfig.save();
	}

	/** Готовый ItemStack для слота (с блеском, если включён). */
	public static ItemStack stack(Slot slot) {
		String id = get(slot);
		if (id == null || id.isBlank()) return ItemStack.EMPTY;
		boolean glint = PetConfig.get().glint;
		return CACHE.computeIfAbsent(id + (glint ? "#g" : ""), k -> {
			Identifier key = Identifier.tryParse(id);
			if (key == null) return ItemStack.EMPTY;
			ItemStack s = new ItemStack(BuiltInRegistries.ITEM.getValue(key));
			if (glint && !s.isEmpty()) s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
			return s;
		});
	}

	public static ParticleOptions trailParticle() {
		return switch (PetConfig.get().trail) {
			case "sparkle" -> ParticleTypes.HAPPY_VILLAGER;
			case "heart" -> ParticleTypes.HEART;
			case "flame" -> ParticleTypes.FLAME;
			case "note" -> ParticleTypes.NOTE;
			case "star" -> ParticleTypes.END_ROD;
			case "snow" -> ParticleTypes.SNOWFLAKE;
			default -> null;
		};
	}

	public static void randomize() {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		PetConfig c = PetConfig.get();
		c.hat = r.nextInt(4) == 0 ? "" : pick(HATS, r);
		c.hold = r.nextInt(3) == 0 ? "" : pick(HOLDS, r);
		c.back = r.nextInt(3) == 0 ? "" : pick(BACKS, r);
		c.glint = r.nextInt(3) == 0;
		c.trail = TRAILS.get(r.nextInt(TRAILS.size()));
		PetConfig.save();
	}

	private static String pick(Map<String, String> m, ThreadLocalRandom r) {
		return m.values().stream().skip(r.nextInt(m.size())).findFirst().orElse("");
	}
}
