package krispasi.omGames.bedwars.config;

/**
 * BedWars configs that ship inside the plugin and are never written to the server folder.
 */
public enum BedwarsConfigFile {
    MATCH("match-settings.yml", "Match Settings"),
    SHOP("shop.yml", "Shop"),
    ROTATING("rotating-items.yml", "Rotating Items"),
    CUSTOM_ITEMS("custom-items.yml", "Custom Items");

    private final String resourceName;
    private final String title;

    BedwarsConfigFile(String resourceName, String title) {
        this.resourceName = resourceName;
        this.title = title;
    }

    public String resourceName() {
        return resourceName;
    }

    public String title() {
        return title;
    }
}
