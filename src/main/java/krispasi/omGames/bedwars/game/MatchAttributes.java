package krispasi.omGames.bedwars.game;

import java.util.ArrayList;
import java.util.Locale;
import krispasi.omGames.bedwars.event.BedwarsMatchEventType;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.upgrade.TeamUpgradeState;
import krispasi.omGames.bedwars.upgrade.TeamUpgradeType;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Player attributes that events and upgrades change, like size and speed.
 */
public final class MatchAttributes {
    private static final double SCALE_DOWN_TIER_ONE = 0.9;
    private static final double SCALE_DOWN_TIER_TWO = 0.8;
    private static final double APRIL_FOOLS_SCALE_MULTIPLIER = 0.5;
    private static final double LONG_ARMS_RANGE_BONUS = 10.0;
    private static final double BLOOD_MOON_HEALTH_MULTIPLIER = 0.5;
    private static final double MOON_BIG_GRAVITY = 0.01;

    private final GameSession session;

    MatchAttributes(GameSession session) {
        this.session = session;
    }

    public double getEffectivePlayerScale(Player player) {
        if (player == null) {
            return GameSession.DEFAULT_PLAYER_SCALE;
        }
        TeamColor team = session.getTeam(player.getUniqueId());
        if (team == null) {
            return resolveMatchEventScaleMultiplier();
        }
        TeamUpgradeState upgrades = session.upgrades().getUpgradeState(team);
        return resolveEffectiveScale(upgrades.getTier(TeamUpgradeType.SCALE_DOWN));
    }

    public void restorePlayerScale(Player player) {
        if (player == null) {
            return;
        }
        applyScale(player, getEffectivePlayerScale(player));
    }

    void applyMatchEventEffects(Player player) {
        if (player == null || session.events().activeMatchEvent == null) {
            return;
        }
        switch (session.events().activeMatchEvent) {
            case SPEEDRUN -> player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED,
                    Integer.MAX_VALUE,
                    1,
                    true,
                    false,
                    true));
            case LONG_ARMS -> setAttributeToDefaultPlus(player, LONG_ARMS_RANGE_BONUS,
                    "BLOCK_INTERACTION_RANGE");
            case MOON_BIG -> setAttributeToValue(player, MOON_BIG_GRAVITY, "GRAVITY");
            case BLOOD_MOON -> {
                setAttributeToDefaultMultiplier(player, BLOOD_MOON_HEALTH_MULTIPLIER,
                        "MAX_HEALTH");
                player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE,
                        Integer.MAX_VALUE,
                        1,
                        true,
                        false,
                        true));
                clampPlayerHealthToMax(player);
            }
            case SUMO -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE,
                        Integer.MAX_VALUE,
                        4,
                        true,
                        false,
                        true));
                setAttributeToDefaultMultiplier(player, 5.0,
                        "KNOCKBACK_RESISTANCE");
            }
            case FALLOUT -> {
                if (session.falloutRuntime != null) {
                    session.falloutRuntime.applyTo(player);
                }
            }
            case THE_RAPTURE -> {
                if (session.raptureRuntime != null) {
                    session.raptureRuntime.applyTo(player);
                }
            }
            default -> {
            }
        }
    }

    void applyScale(Player player, double scale) {
        if (player == null) {
            return;
        }
        org.bukkit.attribute.AttributeInstance instance = resolveAttributeInstance(player, "SCALE");
        if (instance == null) {
            return;
        }
        for (org.bukkit.attribute.AttributeModifier modifier : new ArrayList<>(instance.getModifiers())) {
            instance.removeModifier(modifier);
        }
        instance.setBaseValue(scale);
    }

    private double resolveScaleDownValue(int tier) {
        return switch (tier) {
            case 1 -> SCALE_DOWN_TIER_ONE;
            case 2 -> SCALE_DOWN_TIER_TWO;
            default -> GameSession.DEFAULT_PLAYER_SCALE;
        };
    }

    double resolveEffectiveScale(int scaleDownTier) {
        if (session.events().activeMatchEvent == BedwarsMatchEventType.APRIL_FOOLS) {
            return APRIL_FOOLS_SCALE_MULTIPLIER;
        }
        return resolveScaleDownValue(scaleDownTier);
    }

    private double resolveMatchEventScaleMultiplier() {
        return session.events().activeMatchEvent == BedwarsMatchEventType.APRIL_FOOLS
                ? APRIL_FOOLS_SCALE_MULTIPLIER
                : GameSession.DEFAULT_PLAYER_SCALE;
    }

    private boolean setAttributeToDefaultPlus(LivingEntity entity, double bonus, String... attributeNames) {
        org.bukkit.attribute.AttributeInstance instance = resolveAttributeInstance(entity, attributeNames);
        if (instance == null) {
            return false;
        }
        instance.setBaseValue(instance.getDefaultValue() + bonus);
        return true;
    }

    boolean setAttributeToValue(LivingEntity entity, double value, String... attributeNames) {
        org.bukkit.attribute.AttributeInstance instance = resolveAttributeInstance(entity, attributeNames);
        if (instance == null) {
            return false;
        }
        instance.setBaseValue(value);
        return true;
    }

    boolean setAttributeToDefaultMultiplier(LivingEntity entity, double multiplier, String... attributeNames) {
        org.bukkit.attribute.AttributeInstance instance = resolveAttributeInstance(entity, attributeNames);
        if (instance == null) {
            return false;
        }
        instance.setBaseValue(instance.getDefaultValue() * multiplier);
        return true;
    }

    void resetAttributeToDefault(LivingEntity entity, String... attributeNames) {
        org.bukkit.attribute.AttributeInstance instance = resolveAttributeInstance(entity, attributeNames);
        if (instance != null) {
            instance.setBaseValue(instance.getDefaultValue());
        }
    }

    AttributeInstance resolveAttributeInstance(LivingEntity entity, String... attributeNames) {
        if (entity == null || attributeNames == null) {
            return null;
        }
        for (String attributeName : attributeNames) {
            Attribute attribute = resolveAttribute(attributeName);
            if (attribute == null) {
                continue;
            }
            AttributeInstance instance = entity.getAttribute(attribute);
            if (instance != null) {
                return instance;
            }
        }
        return null;
    }

    private Attribute resolveAttribute(String attributeName) {
        if (attributeName == null || attributeName.isBlank()) {
            return null;
        }
        String normalized = attributeName.trim().toLowerCase(Locale.ROOT);
        if (normalized.contains(":")) {
            NamespacedKey key = NamespacedKey.fromString(normalized);
            return key == null ? null : Registry.ATTRIBUTE.get(key);
        }

        String keyName = normalized;
        if (keyName.startsWith("generic_")) {
            keyName = keyName.substring("generic_".length());
        } else if (keyName.startsWith("player_")) {
            keyName = keyName.substring("player_".length());
        }
        return Registry.ATTRIBUTE.get(NamespacedKey.minecraft(keyName));
    }

    void clampPlayerHealthToMax(Player player) {
        if (player == null || player.isDead()) {
            return;
        }
        double currentHealth = player.getHealth();
        if (currentHealth <= 0.0) {
            return;
        }
        player.setHealth(Math.min(currentHealth, player.getMaxHealth()));
    }
}
