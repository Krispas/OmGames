package krispasi.omGames.hallsofcarnage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The research tree of the camp station, with arrows from each research to the ones it leads to.
 */
final class HallsResearchMenu {
    private static final int BACK_SLOT = 45;
    private static final int MESSAGE_SLOT = 22;

    private enum State {
        DONE(0x56D66E, 0x183A26, NamedTextColor.GREEN),
        READY(0xFFC440, 0x463614, NamedTextColor.GOLD),
        // Connected to a finished research, but there are not enough points yet.
        TOO_EXPENSIVE(0xA8803C, 0x2E2818, NamedTextColor.YELLOW),
        LOCKED(0x4A5468, 0x222733, NamedTextColor.GRAY);

        private final TextColor line;
        private final TextColor fill;
        private final NamedTextColor name;

        State(int line, int fill, NamedTextColor name) {
            this.line = TextColor.color(line);
            this.fill = TextColor.color(fill);
            this.name = name;
        }
    }

    private record Place(int row, int column) {
        int slot() {
            return row * 9 + column;
        }
    }

    private final JavaPlugin plugin;
    private final HallsScenario scenario;
    private final HallsCampRuntime.ResearchAccount account;
    private final Map<String, HallsItemType> itemTypes;
    private final Map<HallsResearchNode, Place> places;

    HallsResearchMenu(JavaPlugin plugin,
                      HallsScenario scenario,
                      HallsCampRuntime.ResearchAccount account,
                      Map<String, HallsItemType> itemTypes) {
        this.plugin = plugin;
        this.scenario = scenario;
        this.account = account;
        this.itemTypes = itemTypes;
        this.places = scenario == null ? Map.of() : place(scenario);
    }

    Inventory create(InventoryHolder holder) {
        Inventory inventory = Bukkit.createInventory(holder, 54, title());
        places.forEach((node, place) -> inventory.setItem(place.slot(), nodeItem(node)));
        if (places.isEmpty()) {
            inventory.setItem(MESSAGE_SLOT, item(Material.BARRIER, Component.text("This scenario has no research.", NamedTextColor.RED), List.of()));
        }
        ItemStack back = item(Material.ARROW, Component.text("Back", NamedTextColor.WHITE),
                List.of(Component.text("Return to the station.", NamedTextColor.GRAY)));
        inventory.setItem(BACK_SLOT, action(back, "station_home", null));
        return inventory;
    }

    private Component title() {
        HallsResearchCanvas canvas = new HallsResearchCanvas(account == null ? 0 : account.points());
        // Bright lines go over dark ones where they share a way.
        for (State state : List.of(State.LOCKED, State.TOO_EXPENSIVE, State.READY, State.DONE)) {
            for (Map.Entry<HallsResearchNode, Place> target : places.entrySet()) {
                for (String prerequisite : target.getKey().prerequisites()) {
                    HallsResearchNode source = scenario.researchNode(prerequisite);
                    Place from = places.get(source);
                    if (from != null && lineState(source, target.getKey()) == state) {
                        canvas.arrow(from.row(), from.column(), target.getValue().row(), target.getValue().column(), state.line);
                    }
                }
            }
        }
        places.forEach((node, place) -> canvas.node(place.row(), place.column(), state(node).line, state(node).fill));
        return canvas.title();
    }

    /** A line is only lit when the research it comes from is finished. */
    private State lineState(HallsResearchNode source, HallsResearchNode target) {
        return isDone(source) ? state(target) : State.LOCKED;
    }

    private State state(HallsResearchNode node) {
        if (isDone(node)) {
            return State.DONE;
        }
        if (!node.root() && node.prerequisites().stream().map(scenario::researchNode).noneMatch(this::isDone)) {
            return State.LOCKED;
        }
        return account != null && account.canUnlock(node.id()) ? State.READY : State.TOO_EXPENSIVE;
    }

    private boolean isDone(HallsResearchNode node) {
        return node != null && account != null && account.isUnlocked(node.id());
    }

    private ItemStack nodeItem(HallsResearchNode node) {
        State state = state(node);
        List<Component> lore = new ArrayList<>();
        if (state != State.DONE) {
            lore.add(Component.text("Costs " + points(node.cost()), NamedTextColor.WHITE));
        }
        lore.add(Component.empty());
        lore.add(Component.text(state == State.DONE ? "You can craft" : "You will be able to craft", NamedTextColor.GRAY));
        for (String itemId : node.unlocks()) {
            HallsItemType type = itemTypes.get(itemId);
            boolean rare = type != null && type.rarity().equals("rare");
            lore.add(Component.text("  " + (type == null ? itemId.replace('_', ' ') : type.name()),
                    rare ? NamedTextColor.GOLD : NamedTextColor.WHITE));
        }
        if (state != State.DONE && !node.root()) {
            lore.add(Component.empty());
            lore.add(Component.text(node.prerequisites().size() == 1 ? "Needs" : "Needs one of these", NamedTextColor.GRAY));
            for (String prerequisite : node.prerequisites()) {
                HallsResearchNode source = scenario.researchNode(prerequisite);
                String name = source == null ? prerequisite.replace('_', ' ') : source.name();
                lore.add(isDone(source)
                        ? Component.text("  \u2714 " + name, NamedTextColor.GREEN)
                        : Component.text("  \u2718 " + name, NamedTextColor.DARK_GRAY));
            }
        }
        lore.add(Component.empty());
        lore.add(switch (state) {
            case DONE -> Component.text("Researched", NamedTextColor.GREEN);
            case READY -> Component.text("Click to research", NamedTextColor.GOLD);
            case TOO_EXPENSIVE -> Component.text("You need " + (node.cost() - (account == null ? 0 : account.points())) + " more "
                    + (node.cost() - (account == null ? 0 : account.points()) == 1 ? "point" : "points"), NamedTextColor.RED);
            case LOCKED -> Component.text("Locked", NamedTextColor.DARK_GRAY);
        });
        ItemStack item = item(Material.PAPER, Component.text(node.name(), state.name), lore);
        setIcon(item, node, state);
        return action(item, state == State.DONE ? null : "research_node", node.id());
    }

    private static String points(int amount) {
        return amount + (amount == 1 ? " point" : " points");
    }

    /** The resource pack has a small icon for every Halls item. It can be dark and show a number. */
    private void setIcon(ItemStack item, HallsResearchNode node, State state) {
        ItemMeta meta = item.getItemMeta();
        String icon = itemTypes.containsKey(node.icon()) || node.unlocks().isEmpty() ? node.icon() : node.unlocks().getFirst();
        meta.setItemModel(new NamespacedKey("om", "hoc_icon_" + icon));
        CustomModelDataComponent data = meta.getCustomModelDataComponent();
        data.setFlags(List.of(state == State.LOCKED));
        data.setFloats(List.of(state == State.DONE ? 0.0f : (float) Math.min(9, node.cost())));
        meta.setCustomModelDataComponent(data);
        item.setItemMeta(meta);
    }

    private static ItemStack item(Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        meta.lore(lore.stream().map(line -> line.decoration(TextDecoration.ITALIC, false)).toList());
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack action(ItemStack item, String action, String value) {
        ItemMeta meta = item.getItemMeta();
        if (action != null) {
            meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "hoc_camp_action"), PersistentDataType.STRING, action);
        }
        if (value != null) {
            meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "hoc_camp_item"), PersistentDataType.STRING, value);
        }
        item.setItemMeta(meta);
        return item;
    }

    /** Researches without a place, or whose place is taken, go into the next free column for how deep in the tree they are. */
    private static Map<HallsResearchNode, Place> place(HallsScenario scenario) {
        List<HallsResearchNode> nodes = scenario.researchNodes().values().stream()
                .sorted(Comparator.comparing((HallsResearchNode node) -> !node.hasGridPosition()).thenComparing(HallsResearchNode::id))
                .toList();
        Map<HallsResearchNode, Place> places = new HashMap<>();
        Set<Place> used = new HashSet<>();
        for (HallsResearchNode node : nodes) {
            Place place = new Place(node.row() - 1, node.column() - 1);
            int start = Math.min(8, depth(scenario, node, new HashSet<>()) * 2);
            for (int i = 0; (!node.hasGridPosition() || used.contains(place)) && i < 9 * HallsResearchCanvas.ROWS; i++) {
                place = new Place(i % HallsResearchCanvas.ROWS, (start + i / HallsResearchCanvas.ROWS) % 9);
                if (!used.contains(place)) {
                    break;
                }
            }
            if (used.add(place)) {
                places.put(node, place);
            }
        }
        return Map.copyOf(places);
    }

    private static int depth(HallsScenario scenario, HallsResearchNode node, Set<String> visiting) {
        if (node == null || !visiting.add(node.id())) {
            return 0;
        }
        int depth = node.prerequisites().stream()
                .mapToInt(prerequisite -> 1 + depth(scenario, scenario.researchNode(prerequisite), visiting))
                .min().orElse(0);
        visiting.remove(node.id());
        return depth;
    }
}
