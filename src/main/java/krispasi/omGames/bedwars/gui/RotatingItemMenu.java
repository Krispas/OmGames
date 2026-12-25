package krispasi.omGames.bedwars.gui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import krispasi.omGames.bedwars.game.GameSession;
import krispasi.omGames.bedwars.game.MatchRotatingItems;
import krispasi.omGames.bedwars.shop.ShopConfig;
import krispasi.omGames.bedwars.shop.ShopItemBehavior;
import krispasi.omGames.bedwars.shop.ShopItemDefinition;
import krispasi.omGames.shared.menu.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Inventory UI for choosing which rotation entries are active for a match.
 * <p>Lets admins toggle any rotating items and upgrades in manual mode.</p>
 */
public class RotatingItemMenu extends Menu {
    private static final int INVENTORY_SIZE = 54;
    private static final int BACK_SLOT = 53;

    private final GameSession session;
    private final UUID viewerId;
    private final Map<Integer, String> itemSlots = new HashMap<>();

    public RotatingItemMenu(GameSession session, Player viewer) {
        super(INVENTORY_SIZE, Component.text("Rotation", NamedTextColor.GOLD));
        this.session = session;
        this.viewerId = viewer.getUniqueId();
        build();
    }

    @Override
    protected void onClick(Player player, int slot, InventoryClickEvent event) {
        if (!player.getUniqueId().equals(viewerId)) {
            return;
        }
        if (!player.isOp()) {
            return;
        }
        if (slot == BACK_SLOT) {
            new TeamAssignMenu(session.getBedwarsManager(), session).open(player);
            return;
        }
        String itemId = itemSlots.get(slot);
        if (itemId == null) {
            return;
        }
        session.rotatingItems().setRotatingMode(MatchRotatingItems.RotatingSelectionMode.MANUAL);
        ShopConfig config = session.getBedwarsManager().getShopConfig();
        ShopItemDefinition definition = config != null ? config.getItem(itemId) : null;
        boolean changed;
        if (definition != null && definition.getBehavior() == ShopItemBehavior.UPGRADE) {
            changed = session.rotatingItems().toggleManualRotatingUpgrade(itemId);
        } else {
            changed = session.rotatingItems().toggleManualRotatingItem(itemId);
        }
        if (!changed) {
            player.sendMessage(Component.text("That rotation entry is no longer valid.", NamedTextColor.RED));
        }
        build();
    }

    private void build() {
        inventory.clear();
        itemSlots.clear();

        ShopConfig config = session.getBedwarsManager().getShopConfig();
        List<String> candidates = new ArrayList<>();
        candidates.addAll(session.rotatingItems().getRotatingItemCandidateIds());
        candidates.addAll(session.rotatingItems().getRotatingUpgradeCandidateIds());
        int slot = 0;
        for (String id : candidates) {
            if (slot >= BACK_SLOT) {
                break;
            }
            ShopItemDefinition definition = config != null ? config.getItem(id) : null;
            if (definition == null) {
                continue;
            }
            ItemStack item = definition.createDisplayItem(null);
            boolean selected = definition.getBehavior() == ShopItemBehavior.UPGRADE
                    ? session.rotatingItems().getManualRotatingUpgradeIds().contains(id)
                    : session.rotatingItems().getManualRotatingItemIds().contains(id);
            item = decorateSelection(item, definition, selected);
            inventory.setItem(slot, item);
            itemSlots.put(slot, id);
            slot++;
        }
        inventory.setItem(BACK_SLOT, buildBackItem());
    }

    private ItemStack decorateSelection(ItemStack item, ShopItemDefinition definition, boolean selected) {
        if (item == null) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        List<Component> lore = meta != null && meta.lore() != null
                ? new ArrayList<>(meta.lore())
                : new ArrayList<>();
        if (definition.getBehavior() == ShopItemBehavior.UPGRADE) {
            lore.add(Component.text("Upgrade", NamedTextColor.DARK_GRAY));
        }
        if (selected) {
            lore.add(Component.text("Selected", NamedTextColor.GREEN));
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        } else {
            lore.add(Component.text("Click to select", NamedTextColor.GRAY));
        }
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack buildBackItem() {
        ItemStack item = new ItemStack(Material.ARROW);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Back", NamedTextColor.YELLOW));
        meta.lore(List.of(Component.text("Return to team setup", NamedTextColor.GRAY)));
        item.setItemMeta(meta);
        return item;
    }
}
