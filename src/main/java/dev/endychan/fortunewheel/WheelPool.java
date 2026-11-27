package dev.endychan.fortunewheel;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** Все блоки и предметы игры, разложенные по "частоте выпадения". */
final class WheelPool {
    enum Tier { MEDIUM, COMMON, RARE }

    /** Совсем малоиспользуемые: выпадают очень редко. */
    private static final Set<String> RARE_EXACT = Set.of(
            "command_block", "chain_command_block", "repeating_command_block", "command_block_minecart",
            "structure_block", "structure_void", "jigsaw", "barrier", "light", "debug_stick",
            "knowledge_book", "bedrock", "end_portal_frame", "spawner", "trial_spawner", "vault",
            "reinforced_deepslate", "dragon_egg", "budding_amethyst", "petrified_oak_slab",
            "heavy_core", "creaking_heart", "test_block", "test_instance_block", "frogspawn",
            "enchanted_golden_apple", "echo_shard", "recovery_compass");

    private static final String[] RARE_CONTAINS = {
            "spawn_egg", "music_disc", "pottery_sherd", "smithing_template", "banner_pattern",
            "_head", "_skull", "infested_", "sculk_", "command_block", "trial_key", "ominous_"};

    /** Блоки и предметы, которые есть везде (камень, земля, листва, зелья, еда, семена...). */
    private static final Set<String> COMMON_EXACT = Set.of(
            "stone", "cobblestone", "dirt", "grass_block", "coarse_dirt", "rooted_dirt", "podzol",
            "mycelium", "sand", "red_sand", "gravel", "deepslate", "cobbled_deepslate", "netherrack",
            "granite", "diorite", "andesite", "tuff", "clay", "snow", "snow_block", "ice",
            "short_grass", "tall_grass", "fern", "large_fern", "dead_bush", "vine", "moss_block",
            "moss_carpet", "bamboo", "sugar_cane", "cactus", "kelp", "seagrass", "lily_pad",
            "brown_mushroom", "red_mushroom", "glow_lichen", "stick", "coal", "bucket",
            "water_bucket", "lava_bucket", "dandelion", "poppy", "blue_orchid", "allium",
            "azure_bluet", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip",
            "oxeye_daisy", "cornflower", "lily_of_the_valley", "sunflower", "lilac",
            "rose_bush", "peony", "potion", "splash_potion", "lingering_potion", "tipped_arrow");

    private final Map<Tier, List<Item>> byTier = new EnumMap<>(Tier.class);
    private final List<Item> all = new ArrayList<>();

    void build() {
        byTier.clear();
        all.clear();
        for (Tier t : Tier.values()) {
            byTier.put(t, new ArrayList<>());
        }
        for (Item item : BuiltInRegistries.ITEM) {
            if (item == Items.AIR) {
                continue;
            }
            all.add(item);
            String path = BuiltInRegistries.ITEM.getKey(item).getPath();
            byTier.get(classify(item, path)).add(item);
        }
        FortuneWheelMod.LOGGER.info("Колесо фортуны: обычных {}, частых {}, редких {}",
                byTier.get(Tier.MEDIUM).size(), byTier.get(Tier.COMMON).size(), byTier.get(Tier.RARE).size());
    }

    private static Tier classify(Item item, String path) {
        if (RARE_EXACT.contains(path)) {
            return Tier.RARE;
        }
        for (String part : RARE_CONTAINS) {
            if (path.contains(part)) {
                return Tier.RARE;
            }
        }
        if (COMMON_EXACT.contains(path)
                || path.endsWith("_log") || path.endsWith("_wood")
                || path.endsWith("_leaves") || path.endsWith("_sapling")
                || path.endsWith("_seeds")) {
            return Tier.COMMON;
        }
        if (new ItemStack(item).has(DataComponents.FOOD)) {
            return Tier.COMMON;
        }
        return Tier.MEDIUM;
    }

    /** Случайный предмет из категории или null, если категория пуста. */
    Item random(Tier tier) {
        List<Item> list = byTier.get(tier);
        if (list == null || list.isEmpty()) {
            return null;
        }
        return list.get(ThreadLocalRandom.current().nextInt(list.size()));
    }

    List<Item> allItems() {
        return all;
    }
}
