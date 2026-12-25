package krispasi.omGames.bedwars.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import krispasi.omGames.shared.menu.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * A page of the BedWars config menu. The content and the click actions come from {@link BedwarsConfigEditor}.
 */
final class BedwarsConfigMenu extends Menu {
    static final int PAGE_SIZE = 45;
    static final int BACK_SLOT = 45;
    static final int PREVIOUS_SLOT = 48;
    static final int RESET_SLOT = 49;
    static final int NEXT_SLOT = 50;

    private final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();

    BedwarsConfigMenu(String title, int size) {
        super(size, Component.text(title, NamedTextColor.DARK_AQUA));
    }

    void put(int slot, ItemStack item, Consumer<ClickType> action) {
        inventory.setItem(slot, item);
        actions.put(slot, action);
    }

    @Override
    protected void onClick(Player player, int slot, InventoryClickEvent event) {
        Consumer<ClickType> action = actions.get(slot);
        // A double click is sent after two normal clicks, so it would count a third time.
        if (action != null && player.isOp() && event.getClick() != ClickType.DOUBLE_CLICK) {
            action.accept(event.getClick());
        }
    }

    static ItemStack icon(Material material, Component name, boolean glowing, List<Component> lore) {
        Material shown = material != null && material.isItem() && !material.isAir() ? material : Material.PAPER;
        ItemStack item = new ItemStack(shown);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        List<Component> lines = new ArrayList<>();
        for (Component line : lore) {
            lines.add(line.decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lines);
        if (glowing) {
            meta.setEnchantmentGlintOverride(true);
        }
        item.setItemMeta(meta);
        return item;
    }
}
