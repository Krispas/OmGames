package krispasi.omGames.bedwars.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.rotation.BedwarsRotationHistoryService;
import krispasi.omGames.bedwars.shop.ShopCategoryType;
import krispasi.omGames.bedwars.shop.ShopConfig;
import krispasi.omGames.bedwars.shop.ShopItemBehavior;
import krispasi.omGames.bedwars.shop.ShopItemDefinition;
import krispasi.omGames.bedwars.upgrade.TeamUpgradeType;
import krispasi.omGames.bedwars.upgrade.TrapType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;

/**
 * Which rotating items and upgrades are for sale in a match.
 */
public final class MatchRotatingItems {
    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    final Set<String> rotatingItemIds = new HashSet<>();
    private final Set<String> rotatingUpgradeIds = new HashSet<>();
    private final List<String> manualRotatingItemIds = new ArrayList<>();
    private final List<String> manualRotatingUpgradeIds = new ArrayList<>();
    private RotatingSelectionMode rotatingMode = RotatingSelectionMode.AUTO;

    MatchRotatingItems(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
    }

    void reset() {
        rotatingItemIds.clear();
        rotatingUpgradeIds.clear();
    }

    public boolean giveAdminRotatingItem(Player player, ShopItemDefinition item, int amount) {
        if (player == null || item == null) {
            return false;
        }
        if (amount <= 0) {
            return false;
        }
        if (session.isLobby()) {
            return false;
        }
        if (!session.isActive() || !session.isParticipant(player.getUniqueId()) || !session.world().isInArenaWorld(player.getWorld())) {
            return false;
        }
        if (item.getBehavior() == ShopItemBehavior.UPGRADE) {
            return false;
        }
        if (!getRotatingItemCandidateIds().contains(item.getId())) {
            return false;
        }
        if (session.events().getShopItemBlockedByMatchEventReason(item) != null) {
            return false;
        }
        if (session.phases().suddenDeathActive && item.isDisabledAfterSuddenDeath()) {
            return false;
        }
        for (int i = 0; i < amount; i++) {
            if (!session.purchases().grantPurchasedItem(player, item)) {
                return false;
            }
        }
        return true;
    }

    public boolean giveAdminRotatingItem(Player requester, Player target, ShopItemDefinition item, int amount) {
        if (requester == null || target == null || item == null) {
            return false;
        }
        if (!session.isParticipant(requester.getUniqueId()) || !session.world().isInArenaWorld(requester.getWorld())) {
            return false;
        }
        if (!session.isParticipant(target.getUniqueId()) || !session.world().isInArenaWorld(target.getWorld())) {
            return false;
        }
        return giveAdminRotatingItem(target, item, amount);
    }

    public Set<String> getRotatingItemIds() {
        return Collections.unmodifiableSet(rotatingItemIds);
    }

    public RotatingSelectionMode getRotatingMode() {
        return rotatingMode;
    }

    public void setRotatingMode(RotatingSelectionMode mode) {
        if (mode == null) {
            return;
        }
        rotatingMode = mode;
        if (rotatingMode == RotatingSelectionMode.MANUAL) {
            syncManualRotatingSelection();
        } else {
            rotatingItemIds.clear();
            rotatingUpgradeIds.clear();
        }
    }

    public RotatingSelectionMode cycleRotatingMode() {
        RotatingSelectionMode[] values = RotatingSelectionMode.values();
        int next = (rotatingMode.ordinal() + 1) % values.length;
        setRotatingMode(values[next]);
        return rotatingMode;
    }

    public List<String> getManualRotatingItemIds() {
        if (bedwarsManager.getShopConfig() != null) {
            sanitizeManualRotatingSelection(getRotatingItemCandidateIds(), getRotatingUpgradeCandidateIds());
        }
        return Collections.unmodifiableList(manualRotatingItemIds);
    }

    public List<String> getManualRotatingUpgradeIds() {
        if (bedwarsManager.getShopConfig() != null) {
            sanitizeManualRotatingSelection(getRotatingItemCandidateIds(), getRotatingUpgradeCandidateIds());
        }
        return Collections.unmodifiableList(manualRotatingUpgradeIds);
    }

    public boolean toggleManualRotatingItem(String id) {
        String normalized = normalizeItemId(id);
        if (normalized == null) {
            return false;
        }
        List<String> itemCandidates = getRotatingItemCandidateIds();
        List<String> upgradeCandidates = getRotatingUpgradeCandidateIds();
        sanitizeManualRotatingSelection(itemCandidates, upgradeCandidates);
        if (!itemCandidates.contains(normalized)) {
            return false;
        }
        if (manualRotatingItemIds.remove(normalized)) {
            syncManualRotatingSelection();
            return true;
        }
        manualRotatingItemIds.add(normalized);
        syncManualRotatingSelection();
        return true;
    }

    public boolean toggleManualRotatingUpgrade(String id) {
        String normalized = normalizeItemId(id);
        if (normalized == null) {
            return false;
        }
        List<String> itemCandidates = getRotatingItemCandidateIds();
        List<String> upgradeCandidates = getRotatingUpgradeCandidateIds();
        sanitizeManualRotatingSelection(itemCandidates, upgradeCandidates);
        if (!upgradeCandidates.contains(normalized)) {
            return false;
        }
        if (manualRotatingUpgradeIds.remove(normalized)) {
            syncManualRotatingSelection();
            return true;
        }
        manualRotatingUpgradeIds.add(normalized);
        syncManualRotatingSelection();
        return true;
    }

    public List<String> getRotatingItemCandidateIds() {
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return List.of();
        }
        List<String> candidates = new ArrayList<>();
        addRotatingItemCandidates(candidates, config.getCategory(ShopCategoryType.ROTATING), config);
        return candidates;
    }

    public List<String> getRotatingUpgradeCandidateIds() {
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return List.of();
        }
        List<String> candidates = new ArrayList<>();
        addRotatingUpgradeCandidates(candidates, resolveRotatingUpgradeCategory(config), config);
        return candidates;
    }

    private void sanitizeManualRotatingSelection(List<String> itemCandidates, List<String> upgradeCandidates) {
        Set<String> validItems = new HashSet<>(itemCandidates);
        LinkedHashSet<String> sanitizedItems = new LinkedHashSet<>();
        for (String id : manualRotatingItemIds) {
            String normalized = normalizeItemId(id);
            if (normalized == null || !validItems.contains(normalized)) {
                continue;
            }
            sanitizedItems.add(normalized);
        }
        manualRotatingItemIds.clear();
        manualRotatingItemIds.addAll(sanitizedItems);

        Set<String> validUpgrades = new HashSet<>(upgradeCandidates);
        LinkedHashSet<String> sanitizedUpgrades = new LinkedHashSet<>();
        for (String id : manualRotatingUpgradeIds) {
            String normalized = normalizeItemId(id);
            if (normalized == null || !validUpgrades.contains(normalized)) {
                continue;
            }
            sanitizedUpgrades.add(normalized);
        }
        manualRotatingUpgradeIds.clear();
        manualRotatingUpgradeIds.addAll(sanitizedUpgrades);
    }

    private void addRotatingItemCandidates(List<String> candidates,
                                           krispasi.omGames.bedwars.shop.ShopCategory category,
                                           ShopConfig config) {
        if (category == null || category.getEntries().isEmpty()) {
            return;
        }
        for (String id : category.getEntries().values()) {
            String normalized = normalizeItemId(id);
            ShopItemDefinition definition = config != null && normalized != null ? config.getItem(normalized) : null;
            if (normalized != null
                    && definition != null
                    && definition.getBehavior() != ShopItemBehavior.UPGRADE
                    && !candidates.contains(normalized)) {
                candidates.add(normalized);
            }
        }
    }

    private void addRotatingUpgradeCandidates(List<String> candidates,
                                              krispasi.omGames.bedwars.shop.ShopCategory category,
                                              ShopConfig config) {
        if (category == null || category.getEntries().isEmpty()) {
            return;
        }
        for (String id : category.getEntries().values()) {
            String normalized = normalizeItemId(id);
            ShopItemDefinition definition = config != null && normalized != null ? config.getItem(normalized) : null;
            if (normalized != null
                    && definition != null
                    && definition.getBehavior() == ShopItemBehavior.UPGRADE
                    && !candidates.contains(normalized)) {
                candidates.add(normalized);
            }
        }
    }

    public boolean isRotatingItemAvailable(ShopItemDefinition item) {
        if (item == null) {
            return false;
        }
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return true;
        }
        krispasi.omGames.bedwars.shop.ShopCategory category = config.getCategory(ShopCategoryType.ROTATING);
        if (category == null || category.getEntries().isEmpty()) {
            return true;
        }
        boolean rotating = category.getEntries().containsValue(item.getId());
        if (!rotating) {
            return true;
        }
        if (session.phases().suddenDeathActive && item.isDisabledAfterSuddenDeath()) {
            return false;
        }
        if (rotatingMode == RotatingSelectionMode.MANUAL) {
            return rotatingItemIds.contains(item.getId());
        }
        if (rotatingItemIds.isEmpty()) {
            return true;
        }
        return rotatingItemIds.contains(item.getId());
    }

    public boolean isRotatingUpgradeAvailable(TeamUpgradeType type) {
        if (type == null) {
            return true;
        }
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return true;
        }
        krispasi.omGames.bedwars.shop.ShopCategory category = resolveRotatingUpgradeCategory(config);
        if (category == null || category.getEntries().isEmpty()) {
            return true;
        }
        boolean hasRotating = false;
        for (String id : category.getEntries().values()) {
            ShopItemDefinition definition = config.getItem(id);
            if (definition == null || definition.getBehavior() != ShopItemBehavior.UPGRADE) {
                continue;
            }
            if (definition.getUpgradeType() != type) {
                continue;
            }
            hasRotating = true;
            boolean selected = rotatingMode == RotatingSelectionMode.MANUAL
                    ? rotatingUpgradeIds.contains(definition.getId())
                    : rotatingUpgradeIds.isEmpty() || rotatingUpgradeIds.contains(definition.getId());
            if (!selected) {
                continue;
            }
            if (session.phases().suddenDeathActive && definition.isDisabledAfterSuddenDeath()) {
                return false;
            }
            return true;
        }
        return !hasRotating;
    }

    public ShopItemDefinition getRotatingUpgradeDefinition(TeamUpgradeType type) {
        if (type == null) {
            return null;
        }
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return null;
        }
        return findRotatingUpgradeDefinition(config, resolveRotatingUpgradeCategory(config), type);
    }

    public boolean isRotatingTrapAvailable(TrapType trap) {
        if (trap == null) {
            return false;
        }
        String itemId = normalizeItemId(trap.rotatingUpgradeItemId());
        if (itemId == null) {
            return true;
        }
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null || !isListedInRotatingUpgradeCategories(config, itemId)) {
            return false;
        }
        ShopItemDefinition definition = config.getItem(itemId);
        if (definition == null) {
            return false;
        }
        if (session.phases().suddenDeathActive && definition.isDisabledAfterSuddenDeath()) {
            return false;
        }
        return isRotatingUpgradeEntrySelected(itemId);
    }

    public ShopItemDefinition getRotatingTrapDefinition(TrapType trap) {
        if (trap == null) {
            return null;
        }
        String itemId = normalizeItemId(trap.rotatingUpgradeItemId());
        if (itemId == null) {
            return null;
        }
        ShopConfig config = bedwarsManager.getShopConfig();
        return config != null ? config.getItem(itemId) : null;
    }

    private ShopItemDefinition findRotatingUpgradeDefinition(ShopConfig config,
                                                             krispasi.omGames.bedwars.shop.ShopCategory category,
                                                             TeamUpgradeType type) {
        if (config == null || category == null || type == null) {
            return null;
        }
        for (String id : category.getEntries().values()) {
            ShopItemDefinition definition = config.getItem(id);
            if (definition == null || definition.getBehavior() != ShopItemBehavior.UPGRADE) {
                continue;
            }
            if (definition.getUpgradeType() == type) {
                return definition;
            }
        }
        return null;
    }

    private boolean isListedInRotatingUpgradeCategories(ShopConfig config, String itemId) {
        if (config == null || itemId == null) {
            return false;
        }
        krispasi.omGames.bedwars.shop.ShopCategory upgradeCategory = resolveRotatingUpgradeCategory(config);
        return upgradeCategory != null && upgradeCategory.getEntries().containsValue(itemId);
    }

    private boolean isRotatingUpgradeEntrySelected(String itemId) {
        if (itemId == null) {
            return false;
        }
        if (rotatingMode == RotatingSelectionMode.MANUAL) {
            return rotatingUpgradeIds.contains(itemId);
        }
        return rotatingUpgradeIds.isEmpty() || rotatingUpgradeIds.contains(itemId);
    }

    void rollRotatingItems() {
        rotatingItemIds.clear();
        rotatingUpgradeIds.clear();
        List<String> itemCandidates = getRotatingItemCandidateIds();
        List<String> upgradeCandidates = getRotatingUpgradeCandidateIds();
        sanitizeManualRotatingSelection(itemCandidates, upgradeCandidates);
        if (rotatingMode == RotatingSelectionMode.MANUAL) {
            for (String id : manualRotatingItemIds) {
                String normalized = normalizeItemId(id);
                if (normalized != null && itemCandidates.contains(normalized)) {
                    rotatingItemIds.add(normalized);
                }
            }
            for (String id : manualRotatingUpgradeIds) {
                String normalized = normalizeItemId(id);
                if (normalized != null && upgradeCandidates.contains(normalized)) {
                    rotatingUpgradeIds.add(normalized);
                }
            }
            return;
        }
        if (session.testMode) {
            rotatingItemIds.addAll(pickRandom(itemCandidates, 2));
            rotatingUpgradeIds.addAll(pickRandom(upgradeCandidates, 1));
        } else {
            BedwarsRotationHistoryService historyService = bedwarsManager.getRotationHistoryService();
            if (historyService != null) {
                historyService.ensureCandidates(itemCandidates, upgradeCandidates);
            }
            List<String> pickedItems = pickByHistory(itemCandidates, 2, true);
            List<String> pickedUpgrades = pickByHistory(upgradeCandidates, 1, false);
            rotatingItemIds.addAll(pickedItems);
            rotatingUpgradeIds.addAll(pickedUpgrades);
            if (historyService != null) {
                historyService.recordItemPicks(pickedItems);
                historyService.recordUpgradePicks(pickedUpgrades);
            }
        }
        normalizeAutoRotatingSelection(itemCandidates, upgradeCandidates);
    }

    private List<String> pickByHistory(List<String> candidates, int count, boolean itemPool) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        int target = Math.max(1, Math.min(count, candidates.size()));
        BedwarsRotationHistoryService historyService = bedwarsManager.getRotationHistoryService();
        if (historyService == null) {
            return pickRandom(candidates, count);
        }
        List<String> remaining = new ArrayList<>(new LinkedHashSet<>(candidates));
        List<String> picked = new ArrayList<>();
        while (picked.size() < target && !remaining.isEmpty()) {
            int min = Integer.MAX_VALUE;
            for (String candidate : remaining) {
                int value = itemPool
                        ? historyService.getItemPickCount(candidate)
                        : historyService.getUpgradePickCount(candidate);
                if (value < min) {
                    min = value;
                }
            }
            List<String> minPool = new ArrayList<>();
            for (String candidate : remaining) {
                int value = itemPool
                        ? historyService.getItemPickCount(candidate)
                        : historyService.getUpgradePickCount(candidate);
                if (value == min) {
                    minPool.add(candidate);
                }
            }
            Collections.shuffle(minPool);
            String selected = minPool.get(0);
            picked.add(selected);
            remaining.remove(selected);
        }
        return picked;
    }

    private krispasi.omGames.bedwars.shop.ShopCategory resolveRotatingUpgradeCategory(ShopConfig config) {
        if (config == null) {
            return null;
        }
        krispasi.omGames.bedwars.shop.ShopCategory upgradeCategory = config.getCategory(ShopCategoryType.ROTATING_UPGRADES);
        if (upgradeCategory != null && !upgradeCategory.getEntries().isEmpty()) {
            return upgradeCategory;
        }
        return config.getCategory(ShopCategoryType.ROTATING);
    }

    private void normalizeAutoRotatingSelection(List<String> itemCandidates, List<String> upgradeCandidates) {
        if (rotatingMode == RotatingSelectionMode.MANUAL) {
            return;
        }
        normalizeAutoSelection(rotatingItemIds, itemCandidates, 2);
        normalizeAutoSelection(rotatingUpgradeIds, upgradeCandidates, 1);
    }

    private void normalizeAutoSelection(Set<String> selected, List<String> candidates, int targetCount) {
        if (selected == null) {
            return;
        }
        if (candidates == null || candidates.isEmpty() || targetCount <= 0) {
            selected.clear();
            return;
        }
        List<String> validCandidates = new ArrayList<>();
        for (String candidate : candidates) {
            String normalized = normalizeItemId(candidate);
            if (normalized != null && !validCandidates.contains(normalized)) {
                validCandidates.add(normalized);
            }
        }
        int target = Math.min(targetCount, validCandidates.size());
        if (target <= 0) {
            selected.clear();
            return;
        }
        selected.retainAll(validCandidates);
        if (selected.size() > target) {
            List<String> ordered = new ArrayList<>(selected);
            selected.clear();
            selected.addAll(ordered.subList(0, target));
            return;
        }
        if (selected.size() == target) {
            return;
        }
        List<String> remaining = new ArrayList<>();
        for (String candidate : validCandidates) {
            if (!selected.contains(candidate)) {
                remaining.add(candidate);
            }
        }
        Collections.shuffle(remaining);
        for (String candidate : remaining) {
            if (selected.size() >= target) {
                break;
            }
            selected.add(candidate);
        }
    }

    void announceCurrentRotatingItems() {
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return;
        }
        if (getRotatingItemCandidateIds().isEmpty() && getRotatingUpgradeCandidateIds().isEmpty()) {
            return;
        }
        List<String> names = new ArrayList<>();
        for (String id : rotatingItemIds) {
            names.add(resolveRotatingItemName(id, config.getItem(id)));
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        String itemText = names.isEmpty() ? "none" : String.join(", ", names);
        List<String> upgradeNames = new ArrayList<>();
        for (String id : rotatingUpgradeIds) {
            upgradeNames.add(resolveRotatingItemName(id, config.getItem(id)));
        }
        upgradeNames.sort(String.CASE_INSENSITIVE_ORDER);
        String upgradeText = upgradeNames.isEmpty() ? "none" : String.join(", ", upgradeNames);
        session.broadcast(Component.text("Rotation Items: ", NamedTextColor.AQUA)
                .append(Component.text(itemText, NamedTextColor.YELLOW))
                .append(Component.text(" | Upgrades: ", NamedTextColor.AQUA))
                .append(Component.text(upgradeText, NamedTextColor.YELLOW)));
    }

    private String resolveRotatingItemName(String id, ShopItemDefinition definition) {
        if (definition != null) {
            String displayName = definition.getDisplayName();
            if (displayName != null && !displayName.isBlank()) {
                return displayName;
            }
            TeamUpgradeType upgradeType = definition.getUpgradeType();
            if (upgradeType != null) {
                return upgradeType.displayName();
            }
        }
        return humanizeRotatingId(id);
    }

    private String humanizeRotatingId(String id) {
        if (id == null || id.isBlank()) {
            return "Unknown";
        }
        String normalized = id.replace('-', ' ').replace('_', ' ').trim();
        if (normalized.isBlank()) {
            return id;
        }
        String[] parts = normalized.split("\\s+");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (part.isBlank()) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(' ');
            }
            String lower = part.toLowerCase(Locale.ROOT);
            builder.append(Character.toUpperCase(lower.charAt(0)));
            if (lower.length() > 1) {
                builder.append(lower.substring(1));
            }
        }
        return builder.length() > 0 ? builder.toString() : id;
    }

    private List<String> pickRandom(List<String> candidates, int count) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        int target = Math.max(1, Math.min(count, candidates.size()));
        if (candidates.size() <= target) {
            return new ArrayList<>(candidates);
        }
        List<String> shuffled = new ArrayList<>(candidates);
        Collections.shuffle(shuffled);
        return new ArrayList<>(shuffled.subList(0, target));
    }

    boolean isRotatingItemCandidate(String id) {
        String normalized = normalizeItemId(id);
        if (normalized == null) {
            return false;
        }
        return getRotatingItemCandidateIds().contains(normalized);
    }

    private void syncManualRotatingSelection() {
        if (rotatingMode != RotatingSelectionMode.MANUAL) {
            return;
        }
        if (bedwarsManager.getShopConfig() != null) {
            sanitizeManualRotatingSelection(getRotatingItemCandidateIds(), getRotatingUpgradeCandidateIds());
        }
        rotatingItemIds.clear();
        rotatingUpgradeIds.clear();
        for (String id : manualRotatingItemIds) {
            String normalized = normalizeItemId(id);
            if (normalized != null) {
                rotatingItemIds.add(normalized);
            }
        }
        for (String id : manualRotatingUpgradeIds) {
            String normalized = normalizeItemId(id);
            if (normalized != null) {
                rotatingUpgradeIds.add(normalized);
            }
        }
    }

    String normalizeItemId(String id) {
        if (id == null) {
            return null;
        }
        String trimmed = id.trim();
        return trimmed.isBlank() ? null : trimmed;
    }

    public enum RotatingSelectionMode {
        AUTO,
        MANUAL
    }
}
