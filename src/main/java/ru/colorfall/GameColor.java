package ru.colorfall;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Цвета игры и блоки, которые считаются «блоками этого цвета». */
public enum GameColor {
	RED("Красный", 0xFF4040, "red", List.of("redstone_block", "nether_wart_block")),
	PURPLE("Фиолетовый", 0x9B30FF, "purple", List.of("amethyst_block")),
	BLUE("Синий", 0x4060FF, "blue", List.of("lapis_block")),
	BLACK("Чёрный", 0x555555, "black", List.of("coal_block")),
	PINK("Розовый", 0xFF8CC8, "pink", List.of()),
	YELLOW("Жёлтый", 0xFFEE30, "yellow", List.of("hay_block")),
	BROWN("Коричневый", 0xA0662E, "brown", List.of()),
	GREEN("Зелёный", 0x30C030, "green", List.of("emerald_block", "moss_block")),
	WHITE("Белый", 0xFFFFFF, "white", List.of("snow_block")),
	LIGHT_BLUE("Голубой", 0x70D0FF, "light_blue", List.of()),
	ORANGE("Оранжевый", 0xFF9020, "orange", List.of()),
	GRAY("Серый", 0x909090, "gray", List.of()),
	CYAN("Бирюзовый", 0x20D0C8, "cyan", List.of()),
	LIME("Лаймовый", 0x80FF20, "lime", List.of("slime_block")),
	GOLD("Золотой", 0xFFC800, null,
		List.of("gold_block", "raw_gold_block", "gold_ore", "deepslate_gold_ore", "nether_gold_ore")),
	LILAC("Сиреневый", 0xD070FF, "magenta", List.of());

	/** Из чего сделаны «цветные» блоки: <цвет>_<суффикс>. */
	private static final String[] SUFFIXES = {
		"wool", "carpet", "concrete", "concrete_powder", "terracotta", "glazed_terracotta",
		"stained_glass", "stained_glass_pane", "shulker_box", "candle"
	};

	public final String title;
	public final int rgb;
	private final String dye;
	private final List<String> extra;
	private final Set<Block> blocks = new HashSet<>();

	GameColor(String title, int rgb, String dye, List<String> extra) {
		this.title = title;
		this.rgb = rgb;
		this.dye = dye;
		this.extra = extra;
	}

	/** Вызывается один раз, когда реестры блоков уже готовы. */
	public static void init() {
		for (GameColor c : values()) {
			c.blocks.clear();
		}
		for (Block block : BuiltInRegistries.BLOCK) {
			ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
			if (!"minecraft".equals(id.getNamespace())) {
				continue;
			}
			String path = id.getPath();
			for (GameColor c : values()) {
				if (c.matchesPath(path)) {
					c.blocks.add(block);
				}
			}
		}
	}

	private boolean matchesPath(String path) {
		if (extra.contains(path)) {
			return true;
		}
		if (dye == null) {
			return false;
		}
		for (String suffix : SUFFIXES) {
			if (path.equals(dye + "_" + suffix)) {
				return true;
			}
		}
		return false;
	}

	public boolean matches(Block block) {
		return blocks.contains(block);
	}

	public String hint() {
		return switch (this) {
			case GOLD -> "золотые блоки и руда";
			default -> "шерсть, бетон, терракота, стекло, ковёр и др. этого цвета";
		};
	}
}
