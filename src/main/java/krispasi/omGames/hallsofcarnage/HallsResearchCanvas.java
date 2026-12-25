package krispasi.omGames.hallsofcarnage;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;

/**
 * Draws the background of the research menu into its title.
 *
 * <p>The resource pack has a font whose letters are pictures: the dark panel, frames, lines and arrows. They are white, so
 * the text color colors them. Each letter has a fixed height in the menu, and invisible spaces with positive and negative
 * widths put it at the right place from left to right. Minecraft draws a title above the slots and below the items.
 *
 * <p>The numbers of the letters have to match {@code font/research.json} in the resource pack.
 */
final class HallsResearchCanvas {
    static final int ROWS = 5;
    private static final Key FONT = Key.key("om", "research");
    // Where Minecraft starts to write a title.
    private static final int TITLE_X = 8;
    private static final int WIDEST_POWER = 4;

    private static final char PANEL = '\uE000';
    private static final char SPACE_LEFT = '\uE010';
    private static final char SPACE_RIGHT = '\uE020';
    private static final char FRAME = '\uE100';
    private static final char FILL = '\uE110';
    private static final char POST = '\uE120';
    private static final char ARROW_RIGHT = '\uE130';
    private static final char ARROW_UP = '\uE140';
    private static final char ARROW_DOWN = '\uE150';
    private static final char BAR = '\uE200';
    private static final char THIN_BAR = '\uE240';
    private static final char THIN_POST = '\uE300';
    private static final char THIN_POST_LONG = '\uE310';
    private static final char ARROW_LEFT = '\uE320';
    private static final char DIGIT = '\uE330';

    private final TextComponent.Builder title = Component.text().font(FONT);
    private final StringBuilder run = new StringBuilder();
    private TextColor runColor = TextColor.color(0xFFFFFF);
    private int cursor = TITLE_X;

    HallsResearchCanvas(int points) {
        letter(PANEL, 0, 176, runColor);
        int x = 154;
        for (char digit : Integer.toString(Math.min(999, Math.max(0, points))).toCharArray()) {
            letter((char) (DIGIT + digit - '0'), x, 5, TextColor.color(0xFFC440));
            x += 6;
        }
    }

    /** The middle of a slot, from the left edge of the menu. */
    private static int middle(int column) {
        return 16 + 18 * column;
    }

    void node(int row, int column, TextColor frame, TextColor fill) {
        letter((char) (FRAME + row), middle(column) - 7, 14, frame);
        letter((char) (FILL + row), middle(column) - 6, 12, fill);
    }

    /** Draws an arrow between two slots. Lines run in the column next to one of them, so those should stay free. */
    void arrow(int fromRow, int fromColumn, int toRow, int toColumn, TextColor color) {
        if (toColumn > fromColumn) {
            int end = middle(toColumn);
            int bend = end - 18;
            if (fromRow == toRow) {
                bar(BAR + fromRow * 8, middle(fromColumn) + 7, end - 11, color);
            } else {
                bar(BAR + fromRow * 8, middle(fromColumn) + 7, bend + 1, color);
                for (int row = Math.min(fromRow, toRow); row < Math.max(fromRow, toRow); row++) {
                    letter((char) (POST + row), bend - 1, 2, color);
                }
                bar(BAR + toRow * 8, bend - 1, end - 11, color);
            }
            letter((char) (ARROW_RIGHT + toRow), end - 11, 3, color);
        } else if (toColumn == fromColumn && toRow == fromRow + 1) {
            letter((char) (ARROW_DOWN + fromRow), middle(fromColumn) - 4, 8, color);
        } else if (toColumn == fromColumn && toRow == fromRow - 1) {
            letter((char) (ARROW_UP + toRow), middle(fromColumn) - 4, 8, color);
        } else if (toRow != fromRow) {
            arrowBack(fromRow, fromColumn, toRow, toColumn, color);
        }
    }

    /** A thin line that leaves on the right of the target's column, above or below the thick ones. */
    private void arrowBack(int fromRow, int fromColumn, int toRow, int toColumn, TextColor color) {
        boolean down = toRow > fromRow;
        int leave = fromRow * 2 + (down ? 1 : 0);
        int arrive = toRow * 2 + (down ? 0 : 1);
        int lane = toColumn == fromColumn ? middle(fromColumn) + 13 : middle(fromColumn) - 13;
        if (toColumn == fromColumn) {
            bar(THIN_BAR + leave * 8, middle(fromColumn) + 7, lane + 1, color);
        } else {
            bar(THIN_BAR + leave * 8, lane, middle(fromColumn) - 7, color);
        }
        for (int row = Math.min(fromRow, toRow); row < Math.max(fromRow, toRow); row++) {
            letter((char) (THIN_POST + row), lane, 1, color);
            if (row > Math.min(fromRow, toRow)) {
                letter((char) (THIN_POST_LONG + row), lane, 1, color);
            }
        }
        bar(THIN_BAR + arrive * 8, middle(toColumn) + 9, lane + 1, color);
        letter((char) (ARROW_LEFT + arrive), middle(toColumn) + 8, 3, color);
    }

    private void bar(int firstLetter, int fromX, int toX, TextColor color) {
        int x = fromX;
        while (x < toX) {
            int power = Math.min(WIDEST_POWER, 31 - Integer.numberOfLeadingZeros(toX - x));
            letter((char) (firstLetter + power), x, 1 << power, color);
            x += 1 << power;
        }
    }

    private void letter(char letter, int x, int width, TextColor color) {
        if (!color.equals(runColor)) {
            endRun();
            runColor = color;
        }
        int distance = x - cursor;
        char space = distance < 0 ? SPACE_LEFT : SPACE_RIGHT;
        for (int power = 0; Math.abs(distance) >> power != 0; power++) {
            if ((Math.abs(distance) >> power & 1) != 0) {
                run.append((char) (space + power));
            }
        }
        run.append(letter);
        // Minecraft leaves one pixel free after every letter.
        cursor = x + width + 1;
    }

    private void endRun() {
        if (!run.isEmpty()) {
            title.append(Component.text(run.toString(), runColor));
            run.setLength(0);
        }
    }

    Component title() {
        endRun();
        return title.build();
    }
}
