package krispasi.omGames.chess;

import org.bukkit.Material;

public record ChessBoardPalette(Material lightBlock, Material darkBlock, Material highlightBlock, Material selectionBlock) {
    public static final ChessBoardPalette DEFAULT = new ChessBoardPalette(
            Material.SMOOTH_QUARTZ,
            Material.COAL_BLOCK,
            Material.SMOOTH_BASALT,
            selectionMaterial()
    );

    // SULFUR was added in 26.2, so it cannot be referenced directly while 26.1 is supported.
    private static Material selectionMaterial() {
        Material sulfur = Material.matchMaterial("SULFUR");
        return sulfur == null ? Material.YELLOW_CONCRETE_POWDER : sulfur;
    }
}
