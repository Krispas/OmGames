package krispasi.omGames.bedwars.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.config.BedwarsConfigEntry.Kind;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/**
 * The {@code /bw config} menu, where OPs change shop and item settings until the next plugin update.
 */
public final class BedwarsConfigEditor implements Listener {
    private static final int MAX_SHOWN_VALUE_LENGTH = 60;

    private final BedwarsManager manager;
    private final BedwarsConfigService configs;
    // Read by the async chat event.
    private final Map<UUID, Prompt> prompts = new ConcurrentHashMap<>();

    private record Prompt(BedwarsConfigEntry entry, BedwarsConfigField field, int page, int listPage) {
    }

    public BedwarsConfigEditor(BedwarsManager manager) {
        this.manager = manager;
        this.configs = manager.getConfigService();
    }

    public void open(Player player) {
        prompts.remove(player.getUniqueId());
        BedwarsConfigMenu menu = new BedwarsConfigMenu("BedWars Config", 27);
        putGroup(menu, 10, player, BedwarsConfigFile.SHOP, Kind.SHOP_ITEM, "Shop Items", Material.EMERALD);
        putGroup(menu, 11, player, BedwarsConfigFile.SHOP, Kind.CATEGORY, "Shop Categories", Material.CHEST);
        putGroup(menu, 13, player, BedwarsConfigFile.ROTATING, Kind.SHOP_ITEM, "Rotating Items", Material.CLOCK);
        putGroup(menu, 14, player, BedwarsConfigFile.ROTATING, Kind.CATEGORY, "Rotating Categories", Material.ENDER_CHEST);
        putGroup(menu, 16, player, BedwarsConfigFile.CUSTOM_ITEMS, Kind.CUSTOM_ITEM, "Custom Items", Material.FIRE_CHARGE);
        int changes = 0;
        for (BedwarsConfigFile file : BedwarsConfigFile.values()) {
            changes += configs.changeCount(file, "");
        }
        menu.put(22, BedwarsConfigMenu.icon(Material.BARRIER, Component.text("Reset Everything", NamedTextColor.RED), false,
                List.of(gray("Changed settings: " + changes),
                        gray("Changes are temporary: a plugin update"),
                        gray("replaces them with its own values."),
                        yellow("Shift-click to reset now"))), click -> {
            if (!click.isShiftClick()) {
                return;
            }
            for (BedwarsConfigFile file : BedwarsConfigFile.values()) {
                report(player, configs.reset(file, ""), "Reset " + file.title() + ".");
            }
            manager.reloadItemConfigs();
            open(player);
        });
        player.openInventory(menu.getInventory());
    }

    private void putGroup(BedwarsConfigMenu menu, int slot, Player player, BedwarsConfigFile file, Kind kind,
                          String title, Material icon) {
        List<BedwarsConfigEntry> entries = configs.entries(file, kind);
        int changes = entries.stream().mapToInt(entry -> configs.changeCount(file, entry.path())).sum();
        menu.put(slot, BedwarsConfigMenu.icon(icon, Component.text(title, NamedTextColor.GOLD), changes > 0,
                List.of(gray("Entries: " + entries.size()), gray("Changed settings: " + changes),
                        yellow("Click to open"))), click -> openList(player, file, kind, title, 0));
    }

    private void openList(Player player, BedwarsConfigFile file, Kind kind, String title, int page) {
        BedwarsConfigMenu menu = new BedwarsConfigMenu(title, 54);
        putPage(menu, configs.entries(file, kind), page, target -> openList(player, file, kind, title, target),
                (slot, entry) -> {
                    int changes = configs.changeCount(file, entry.path());
                    menu.put(slot, BedwarsConfigMenu.icon(iconOf(entry), Component.text(entry.id(), NamedTextColor.AQUA),
                            changes > 0, List.of(gray("Changed settings: " + changes), yellow("Click to edit"))),
                            click -> openEntry(player, entry, 0, page));
                });
        putBack(menu, () -> open(player));
        player.openInventory(menu.getInventory());
    }

    private void openEntry(Player player, BedwarsConfigEntry entry, int page, int listPage) {
        BedwarsConfigMenu menu = new BedwarsConfigMenu(entry.id(), 54);
        putPage(menu, configs.fields(entry), page, target -> openEntry(player, entry, target, listPage),
                (slot, field) -> menu.put(slot, fieldIcon(entry, field), click -> {
                    if (click.isRightClick()) {
                        apply(player, entry, field, configs.reset(entry.file(), field.path()));
                        openEntry(player, entry, page, listPage);
                    } else if (click.isLeftClick()) {
                        change(player, new Prompt(entry, field, page, listPage));
                    }
                }));
        menu.put(BedwarsConfigMenu.RESET_SLOT, BedwarsConfigMenu.icon(Material.BARRIER,
                Component.text("Reset " + entry.id(), NamedTextColor.RED), false,
                List.of(yellow("Shift-click to use the plugin defaults"))), click -> {
            if (click.isShiftClick()) {
                report(player, configs.reset(entry.file(), entry.path()), "Reset " + entry.id() + ".");
                manager.reloadItemConfigs();
                openEntry(player, entry, page, listPage);
            }
        });
        putBack(menu, () -> openList(player, entry.file(), entry.kind(), listTitle(entry), listPage));
        player.openInventory(menu.getInventory());
    }

    private interface SlotFiller<T> {
        void fill(int slot, T value);
    }

    private <T> void putPage(BedwarsConfigMenu menu, List<T> values, int page, IntConsumer openPage, SlotFiller<T> filler) {
        int start = page * BedwarsConfigMenu.PAGE_SIZE;
        int end = Math.min(values.size(), start + BedwarsConfigMenu.PAGE_SIZE);
        for (int index = start; index < end; index++) {
            filler.fill(index - start, values.get(index));
        }
        if (page > 0) {
            menu.put(BedwarsConfigMenu.PREVIOUS_SLOT, BedwarsConfigMenu.icon(Material.ARROW,
                    Component.text("Previous Page", NamedTextColor.YELLOW), false, List.of()),
                    click -> openPage.accept(page - 1));
        }
        if (end < values.size()) {
            menu.put(BedwarsConfigMenu.NEXT_SLOT, BedwarsConfigMenu.icon(Material.ARROW,
                    Component.text("Next Page", NamedTextColor.YELLOW), false, List.of()),
                    click -> openPage.accept(page + 1));
        }
    }

    private void putBack(BedwarsConfigMenu menu, Runnable back) {
        menu.put(BedwarsConfigMenu.BACK_SLOT, BedwarsConfigMenu.icon(Material.OAK_DOOR,
                Component.text("Back", NamedTextColor.YELLOW), false, List.of()), click -> back.run());
    }

    private ItemStack fieldIcon(BedwarsConfigEntry entry, BedwarsConfigField field) {
        Object value = configs.get(entry.file()).get(field.path());
        boolean changed = configs.isChanged(entry.file(), field.path());
        List<Component> lore = new ArrayList<>();
        lore.add(Component.text("Value: ", NamedTextColor.GRAY)
                .append(Component.text(shown(value), changed ? NamedTextColor.GREEN : NamedTextColor.WHITE)));
        if (changed) {
            lore.add(gray("Plugin default: " + shown(configs.defaultValue(entry.file(), field.path()))));
        }
        if (field.label().startsWith("entries.")) {
            lore.add(gray("Shop slot. Use -1 to hide the item."));
        } else if (field.label().startsWith("enchants.")) {
            lore.add(gray("Use 0 to remove the enchantment."));
        }
        lore.add(yellow(switch (field.type()) {
            case TOGGLE, CHOICE -> "Left-click to switch";
            default -> "Left-click to type a value in chat";
        }));
        if (changed) {
            lore.add(yellow("Right-click to reset"));
        }
        Material icon = switch (field.type()) {
            case MATERIAL -> materialOf(value);
            case TOGGLE -> Boolean.TRUE.equals(value) ? Material.LIME_DYE : Material.GRAY_DYE;
            case CHOICE -> Material.COMPARATOR;
            case INTEGER, DECIMAL -> Material.REPEATER;
            default -> Material.NAME_TAG;
        };
        return BedwarsConfigMenu.icon(icon, Component.text(field.label(), NamedTextColor.AQUA), changed, lore);
    }

    private void change(Player player, Prompt prompt) {
        BedwarsConfigField field = prompt.field();
        BedwarsConfigEntry entry = prompt.entry();
        Object value = configs.get(entry.file()).get(field.path());
        switch (field.type()) {
            case TOGGLE -> {
                apply(player, entry, field, configs.set(entry.file(), field, !Boolean.TRUE.equals(value)));
                openEntry(player, entry, prompt.page(), prompt.listPage());
            }
            case CHOICE -> {
                int next = (field.choices().indexOf(String.valueOf(value)) + 1) % field.choices().size();
                apply(player, entry, field, configs.set(entry.file(), field, field.choices().get(next)));
                openEntry(player, entry, prompt.page(), prompt.listPage());
            }
            default -> {
                player.closeInventory();
                prompts.put(player.getUniqueId(), prompt);
                player.sendMessage(Component.text(entry.id() + " " + field.label() + " is " + shown(value)
                        + ". Type " + field.hint() + " in chat, or \"cancel\".", NamedTextColor.YELLOW));
            }
        }
    }

    private void answer(Player player, String message) {
        Prompt prompt = prompts.get(player.getUniqueId());
        if (prompt == null || !player.isOnline()) {
            return;
        }
        if (!player.isOp() || message.trim().equalsIgnoreCase("cancel")) {
            prompts.remove(player.getUniqueId());
            player.sendMessage(Component.text("Nothing was changed.", NamedTextColor.YELLOW));
            if (player.isOp()) {
                openEntry(player, prompt.entry(), prompt.page(), prompt.listPage());
            }
            return;
        }
        String input = message;
        if (prompt.field().type() == BedwarsConfigField.Type.MATERIAL && message.trim().equalsIgnoreCase("hand")) {
            input = player.getInventory().getItemInMainHand().getType().name();
        }
        String problem;
        try {
            problem = configs.set(prompt.entry().file(), prompt.field(), prompt.field().parse(input));
        } catch (IllegalArgumentException ex) {
            problem = ex.getMessage();
        }
        if (problem != null) {
            // The prompt stays open for another try.
            player.sendMessage(Component.text(problem + " Try again, or type \"cancel\".", NamedTextColor.RED));
            return;
        }
        prompts.remove(player.getUniqueId());
        apply(player, prompt.entry(), prompt.field(), null);
        openEntry(player, prompt.entry(), prompt.page(), prompt.listPage());
    }

    private void apply(Player player, BedwarsConfigEntry entry, BedwarsConfigField field, String problem) {
        String value = shown(configs.get(entry.file()).get(field.path()));
        report(player, problem, entry.id() + " " + field.label() + " is now " + value + ".");
        if (problem == null) {
            manager.reloadItemConfigs();
            manager.getPlugin().getLogger().info(player.getName() + " set BedWars " + entry.file().resourceName()
                    + " " + field.path() + " to " + value + ".");
        }
    }

    private void report(Player player, String problem, String success) {
        player.sendMessage(problem == null
                ? Component.text(success, NamedTextColor.GREEN)
                : Component.text(problem, NamedTextColor.RED));
    }

    private Material iconOf(BedwarsConfigEntry entry) {
        YamlConfiguration config = configs.get(entry.file());
        return materialOf(config.get(entry.path() + (entry.kind() == Kind.CATEGORY ? ".icon" : ".material")));
    }

    private static Material materialOf(Object name) {
        return switch (String.valueOf(name).toUpperCase(Locale.ROOT)) {
            case "IRON" -> Material.IRON_INGOT;
            case "GOLD" -> Material.GOLD_INGOT;
            default -> Material.matchMaterial(String.valueOf(name));
        };
    }

    private static String listTitle(BedwarsConfigEntry entry) {
        return switch (entry.kind()) {
            case CUSTOM_ITEM -> "Custom Items";
            case SHOP_ITEM -> entry.file() == BedwarsConfigFile.SHOP ? "Shop Items" : "Rotating Items";
            case CATEGORY -> entry.file() == BedwarsConfigFile.SHOP ? "Shop Categories" : "Rotating Categories";
        };
    }

    private static String shown(Object value) {
        if (value == null) {
            return "not set";
        }
        String text = value instanceof List<?> list
                ? String.join(" | ", list.stream().map(String::valueOf).toList())
                : String.valueOf(value);
        return text.length() <= MAX_SHOWN_VALUE_LENGTH ? text : text.substring(0, MAX_SHOWN_VALUE_LENGTH) + "...";
    }

    private static Component gray(String text) {
        return Component.text(text, NamedTextColor.GRAY);
    }

    private static Component yellow(String text) {
        return Component.text(text, NamedTextColor.YELLOW);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof BedwarsConfigMenu menu)) {
            return;
        }
        event.setCancelled(true);
        // Without a double-click check the second click would count twice.
        if (event.getWhoClicked().isOp() && event.getClick() != ClickType.DOUBLE_CLICK) {
            menu.click(event.getRawSlot(), event.getClick());
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof BedwarsConfigMenu) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        if (!prompts.containsKey(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        String message = event.getMessage();
        manager.getPlugin().getServer().getScheduler().runTask(manager.getPlugin(), () -> answer(player, message));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        prompts.remove(event.getPlayer().getUniqueId());
    }
}
