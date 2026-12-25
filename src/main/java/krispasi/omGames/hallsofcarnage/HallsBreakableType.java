package krispasi.omGames.hallsofcarnage;

import java.util.List;
import org.bukkit.Material;

/**
 * A prop that players break for loot. An empty level type means that it can appear in all of them.
 */
public record HallsBreakableType(String id,
                                 String levelType,
                                 String rarity,
                                 String breakMessage,
                                 float hitboxHeight,
                                 Material particleMaterial,
                                 String sound,
                                 List<String> scrapDrops,
                                 List<HallsModelPart> parts,
                                 List<LootEntry> loot) {
    public HallsBreakableType {
        scrapDrops = List.copyOf(scrapDrops);
        parts = List.copyOf(parts);
        loot = List.copyOf(loot);
    }

    public record LootEntry(String item, int weight, int minAmount, int maxAmount) {
        public LootEntry {
            weight = Math.max(1, weight);
            minAmount = Math.max(1, minAmount);
            maxAmount = Math.max(minAmount, maxAmount);
        }
    }
}
