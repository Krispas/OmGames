package krispasi.omGames.bedwars.config;

/**
 * One item, shop category or group of match settings that can be opened in the config menu.
 */
public record BedwarsConfigEntry(BedwarsConfigFile file, String path, String id, Kind kind) {
    public enum Kind {
        SHOP_ITEM,
        CATEGORY,
        CUSTOM_ITEM,
        MATCH_SETTINGS
    }
}
