package krispasi.omGames.hallsofcarnage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import krispasi.omGames.MockServerTest;
import krispasi.omGames.OmGames;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HallsResearchMenuTest extends MockServerTest {
    private OmGames plugin;
    private List<HallsScenario> scenarios;
    private Map<String, HallsItemType> itemTypes;

    @BeforeEach
    void setUp() {
        plugin = startOmGames();
        HallsOfCarnageManager manager = readField(plugin, "hallsOfCarnageManager");
        scenarios = readField(manager, "scenarios");
        itemTypes = readField(manager, "itemTypes");
    }

    /** Only the pack knows icons of items, and lines need the columns between the researches. */
    @Test
    void everyResearchHasAnIconAndRoomForLines() {
        for (HallsScenario scenario : scenarios) {
            Set<Integer> places = new HashSet<>();
            for (HallsResearchNode node : scenario.researchNodes().values()) {
                assertTrue(itemTypes.containsKey(node.icon()), node.id());
                assertEquals(1, node.column() % 2, node.id());
                assertTrue(node.row() >= 1 && node.row() <= HallsResearchCanvas.ROWS, node.id());
                assertTrue(places.add(node.row() * 9 + node.column()), node.id());
            }
        }
    }

    @Test
    void menuShowsWhatCanBeResearched() {
        Inventory menu = menu("untold_depths", 1, "basics", "improved_gear", "sturdy_armor");
        assertTrue(lore(menu, 3, 3).contains("Researched"));
        assertNull(action(menu, 3, 3));

        assertTrue(lore(menu, 4, 3).contains("Click to research"));
        assertEquals("research_node", action(menu, 4, 3));

        // Stormcraft costs 2 and needs sturdy armor or royal equipment.
        assertTrue(lore(menu, 4, 7).contains("You need 1 more point"));
        assertTrue(lore(menu, 4, 7).contains("\u2714 Sturdy Armor"));
        assertTrue(lore(menu, 4, 7).contains("\u2718 Royal Equipment"));

        assertTrue(lore(menu, 5, 9).contains("Locked"));
        assertEquals(List.of(true), slot(menu, 5, 9).getItemMeta().getCustomModelDataComponent().getFlags());
        assertEquals(List.of(2.0f), slot(menu, 5, 9).getItemMeta().getCustomModelDataComponent().getFloats());
        assertEquals("om:hoc_icon_sculk_maul", slot(menu, 5, 9).getItemMeta().getItemModel().toString());
    }

    /** Lines have the color of the research they lead to, once the one before is finished. */
    @Test
    void linesFollowTheProgress() {
        long before = greenLetters(title("untold_depths", 0, "basics"));
        long after = greenLetters(title("untold_depths", 0, "basics", "improved_gear"));
        assertTrue(after > before);
        assertFalse(title("dammed_corridors", 12).children().isEmpty());
    }

    private long greenLetters(TextComponent title) {
        return title.children().stream().filter(part -> part.color().value() == 0x56D66E)
                .mapToLong(part -> ((TextComponent) part).content().length()).sum();
    }

    TextComponent title(String scenario, int points, String... done) {
        HallsResearchMenu menu = research(scenario, points, done);
        return (TextComponent) invoke(menu, "title");
    }

    private static Object invoke(Object target, String method) {
        try {
            var found = target.getClass().getDeclaredMethod(method);
            found.setAccessible(true);
            return found.invoke(target);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    private Inventory menu(String scenario, int points, String... done) {
        return research(scenario, points, done).create(null);
    }

    private HallsResearchMenu research(String scenarioId, int points, String... done) {
        HallsScenario scenario = scenarios.stream().filter(candidate -> candidate.id().equals(scenarioId)).findFirst().orElseThrow();
        Set<String> unlocked = Set.of(done);
        return new HallsResearchMenu(plugin, scenario, new HallsCampRuntime.ResearchAccount() {
            @Override
            public int points() {
                return points;
            }

            @Override
            public boolean isUnlocked(String nodeId) {
                return unlocked.contains(nodeId);
            }

            @Override
            public boolean isItemResearched(String itemId) {
                return false;
            }

            @Override
            public boolean canUnlock(String nodeId) {
                HallsResearchNode node = scenario.researchNode(nodeId);
                return node.cost() <= points && (node.root() || node.prerequisites().stream().anyMatch(unlocked::contains));
            }

            @Override
            public boolean unlock(String nodeId) {
                return false;
            }
        }, itemTypes);
    }

    private static ItemStack slot(Inventory menu, int row, int column) {
        ItemStack item = menu.getItem((row - 1) * 9 + column - 1);
        assertEquals(Material.PAPER, item.getType());
        return item;
    }

    private static String lore(Inventory menu, int row, int column) {
        StringBuilder text = new StringBuilder();
        for (Component line : slot(menu, row, column).getItemMeta().lore()) {
            text.append(PlainTextComponentSerializer.plainText().serialize(line)).append('\n');
        }
        return text.toString();
    }

    private String action(Inventory menu, int row, int column) {
        return slot(menu, row, column).getItemMeta().getPersistentDataContainer()
                .get(new NamespacedKey(plugin, "hoc_camp_action"), PersistentDataType.STRING);
    }
}
