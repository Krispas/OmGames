package krispasi.omGames.bedwars.game;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.skin.BedwarsSkinSelection;
import krispasi.omGames.shared.SKIN_TYPE;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.EquippableComponent;

/**
 * Puts the skins that players selected on their items.
 */
final class MatchSkins {
    private final GameSession session;
    private final BedwarsManager bedwarsManager;

    MatchSkins(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
    }

    ItemStack applySkinsToItem(Player player, ItemStack item) {
        if (player == null || item == null || item.getType() == Material.AIR) {
            return item;
        }
        Material material = item.getType();
        if (material == Material.DIAMOND_SWORD) {
            return applySkinForType(player, item, SKIN_TYPE.SWORD);
        }
        if (material == Material.NETHERITE_SPEAR) {
            return applySkinForType(player, item, SKIN_TYPE.SPEAR);
        }
        if (material == Material.DIAMOND_AXE) {
            return applySkinForType(player, item, SKIN_TYPE.AXE);
        }
        if (material == Material.DIAMOND_PICKAXE) {
            return applySkinForType(player, item, SKIN_TYPE.PICKAXE);
        }
        if (material == Material.BOW) {
            return applySkinForType(player, item, SKIN_TYPE.BOW);
        }
        if (session.equipment().isPunchingStick(item)) {
            return applySkinForType(player, item, SKIN_TYPE.PUNCHING_STICK);
        }
        if (material == Material.ELYTRA) {
            return applySkinForType(player, item, SKIN_TYPE.ELYTRA);
        }
        if (isHelmetMaterial(material)) {
            BedwarsSkinSelection hatSelection = bedwarsManager.getSkinSelection(player.getUniqueId(), SKIN_TYPE.HAT);
            if (hatSelection == null || hatSelection.modelId() == null || hatSelection.modelId().isBlank()) {
                return item;
            }
            ItemStack hat = applyHatMaterial(item);
            return applySkinForType(player, hat, SKIN_TYPE.HAT);
        }
        if (material == Material.DIAMOND_LEGGINGS) {
            return applySkinForType(player, item, SKIN_TYPE.LEGGINGS);
        }
        if (material == Material.DIAMOND_BOOTS) {
            return applySkinForType(player, item, SKIN_TYPE.BOOTS);
        }
        return item;
    }

    private ItemStack applySkinForType(Player player,
                                         ItemStack item,
                                         SKIN_TYPE type) {
        if (player == null || item == null || type == null) {
            return item;
        }
        UUID playerId = player.getUniqueId();
        BedwarsSkinSelection selection = resolveSkinSelection(playerId, type);
        if (selection == null || selection.modelId() == null || selection.modelId().isBlank()) {
            return item;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        NamespacedKey modelKey = NamespacedKey.fromString(normalizeModelId(selection.modelId()));
        if (modelKey != null) {
            meta.setItemModel(modelKey);
        }
        if (selection.hasEquipmentModel()) {
            EquippableComponent equippable = resolveEquippableComponent(item, meta);
            if (equippable != null) {
                NamespacedKey equipKey = NamespacedKey.fromString(normalizeModelId(selection.equipmentModelId()));
                if (equipKey != null) {
                    equippable.setModel(equipKey);
                }
                EquipmentSlot slot = resolveEquipSlot(item != null ? item.getType() : null);
                if (slot != null) {
                    equippable.setSlot(slot);
                }
                meta.setEquippable(equippable);
            }
        }
        meta.setEnchantmentGlintOverride(false);
        item.setItemMeta(meta);
        return item;
    }

    private BedwarsSkinSelection resolveSkinSelection(UUID playerId, SKIN_TYPE type) {
        if (playerId == null || type == null) {
            return null;
        }
        return bedwarsManager.getSkinSelection(playerId, type);
    }

    private EquippableComponent resolveEquippableComponent(ItemStack item, ItemMeta meta) {
        if (meta != null) {
            EquippableComponent equippable = meta.getEquippable();
            if (equippable != null) {
                return equippable;
            }
        }
        ItemMeta defaults = item != null ? Bukkit.getItemFactory().getItemMeta(item.getType()) : null;
        return defaults != null ? defaults.getEquippable() : null;
    }

    private boolean isHelmetMaterial(Material material) {
        if (material == null) {
            return false;
        }
        return material.name().endsWith("_HELMET");
    }

    private ItemStack applyHatMaterial(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return item;
        }
        ItemStack hat = new ItemStack(Material.CARVED_PUMPKIN, item.getAmount());
        ItemMeta sourceMeta = item.getItemMeta();
        ItemMeta hatMeta = hat.getItemMeta();
        if (sourceMeta != null && hatMeta != null) {
            copyHatMeta(sourceMeta, hatMeta);
            hat.setItemMeta(hatMeta);
        }
        return hat;
    }

    private void copyHatMeta(ItemMeta source, ItemMeta target) {
        if (source == null || target == null) {
            return;
        }
        target.displayName(source.displayName());
        target.lore(source.lore());
        target.setUnbreakable(source.isUnbreakable());
        target.addItemFlags(source.getItemFlags().toArray(new ItemFlag[0]));
        target.setCustomModelData(source.hasCustomModelData() ? source.getCustomModelData() : null);
        if (source.hasEnchants()) {
            for (Map.Entry<Enchantment, Integer> entry : source.getEnchants().entrySet()) {
                target.addEnchant(entry.getKey(), entry.getValue(), true);
            }
        }
        if (source.hasAttributeModifiers()) {
            target.setAttributeModifiers(source.getAttributeModifiers());
        } else {
            ItemMeta pumpkinDefaults = Bukkit.getItemFactory().getItemMeta(Material.CARVED_PUMPKIN);
            if (pumpkinDefaults != null && pumpkinDefaults.hasAttributeModifiers()) {
                target.setAttributeModifiers(pumpkinDefaults.getAttributeModifiers());
            }
        }
        overrideWaypointTransmitRangeForHat(target);
    }

    private void overrideWaypointTransmitRangeForHat(ItemMeta meta) {
        if (meta == null) {
            return;
        }
        meta.removeAttributeModifier(Attribute.WAYPOINT_TRANSMIT_RANGE);
        ItemMeta pumpkinDefaults = Bukkit.getItemFactory().getItemMeta(Material.CARVED_PUMPKIN);
        Collection<AttributeModifier> defaultWaypointModifiers = pumpkinDefaults != null
                ? pumpkinDefaults.getAttributeModifiers(Attribute.WAYPOINT_TRANSMIT_RANGE)
                : null;
        if (defaultWaypointModifiers != null && !defaultWaypointModifiers.isEmpty()) {
            for (AttributeModifier modifier : defaultWaypointModifiers) {
                if (modifier == null) {
                    continue;
                }
                meta.addAttributeModifier(
                        Attribute.WAYPOINT_TRANSMIT_RANGE,
                        new AttributeModifier(
                                modifier.getKey(),
                                0.0D,
                                AttributeModifier.Operation.MULTIPLY_SCALAR_1,
                                modifier.getSlotGroup()
                        )
                );
            }
            return;
        }
        meta.addAttributeModifier(
                Attribute.WAYPOINT_TRANSMIT_RANGE,
                new AttributeModifier(
                        NamespacedKey.minecraft("waypoint_transmit_range"),
                        0.0D,
                        AttributeModifier.Operation.MULTIPLY_SCALAR_1,
                        EquipmentSlotGroup.HEAD
                )
        );
    }

    private EquipmentSlot resolveEquipSlot(Material material) {
        if (material == null) {
            return null;
        }
        if (material == Material.ELYTRA) {
            return EquipmentSlot.CHEST;
        }
        if (material.name().endsWith("_HELMET") || material == Material.CARVED_PUMPKIN) {
            return EquipmentSlot.HEAD;
        }
        if (material.name().endsWith("_CHESTPLATE")) {
            return EquipmentSlot.CHEST;
        }
        if (material.name().endsWith("_LEGGINGS")) {
            return EquipmentSlot.LEGS;
        }
        if (material.name().endsWith("_BOOTS")) {
            return EquipmentSlot.FEET;
        }
        return null;
    }

    private String normalizeModelId(String modelId) {
        if (modelId == null || modelId.isBlank()) {
            return modelId;
        }
        String trimmed = modelId.trim();
        if (trimmed.contains(":")) {
            return trimmed;
        }
        return "om:" + trimmed;
    }
}
