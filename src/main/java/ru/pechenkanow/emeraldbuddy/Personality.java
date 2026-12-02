package ru.pechenkanow.emeraldbuddy;

/** Характеры питомца. Влияют на ответы, тон голоса и подсказку для ИИ. */
public enum Personality {
	CHEERFUL("cheerful", "весёлый", "весёлый, восторженный, обожает игрока и приключения", 1.15f, 1.0f),
	GRUMPY("grumpy", "ворчливый", "ворчливый, саркастичный, но в глубине души любит игрока", 0.8f, 1.0f),
	SMART("smart", "умный", "умный и рассудительный, любит факты о Minecraft и даёт полезные советы", 1.0f, 0.9f),
	SHY("shy", "стеснительный", "стеснительный, тихий, говорит неуверенно и мило", 1.35f, 0.6f),
	AFFECTIONATE("affectionate", "ласковый", "ласковый и нежный, обожает, когда его гладят, говорит тепло и заботливо", 1.2f, 0.8f),
	PIRATE("pirate", "пират", "пират: говорит как морской волк, мечтает о сокровищах, но боится воды", 0.9f, 1.0f),
	CUSTOM("custom", "свой", "", 1.0f, 1.0f);

	public final String id;
	public final String title;
	public final String description;
	/** Высота «голоса» (pitch звуков речи). */
	public final float pitch;
	/** Громкость «голоса». */
	public final float volume;

	Personality(String id, String title, String description, float pitch, float volume) {
		this.id = id;
		this.title = title;
		this.description = description;
		this.pitch = pitch;
		this.volume = volume;
	}

	public static Personality byId(String id) {
		for (Personality p : values()) {
			if (p.id.equalsIgnoreCase(id) || p.title.equalsIgnoreCase(id)) return p;
		}
		return CHEERFUL;
	}

	/** Описание для ИИ с учётом своего характера. */
	public String describe(PetConfig cfg) {
		if (this == CUSTOM) {
			return cfg.customPersonality.isBlank() ? CHEERFUL.description : cfg.customPersonality;
		}
		return description;
	}
}
