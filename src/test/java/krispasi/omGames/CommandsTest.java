package krispasi.omGames;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/**
 * Runs every command with everything the tab completion offers, and with nonsense. None of it may throw an error.
 */
class CommandsTest extends MockServerTest {
    private static final List<String> NONSENSE = List.of("-1", "1", "abc", "999999999999");
    // Fewer suggestions are followed the longer a command gets, or there would be millions of them.
    private static final int[] FOLLOWED_SUGGESTIONS = {60, 60, 8, 4, 4};

    private OmGames plugin;
    private int executed;

    @BeforeEach
    void setUp() {
        for (String world : List.of("bedwars_lobby", "bedwars", "om:halls_of_carnage")) {
            server.addWorld(new TestWorld(world));
        }
        plugin = startOmGames();
    }

    @Test
    void operatorsCanRunEverything() {
        PlayerMock player = server.addPlayer("Admin");
        player.setOp(true);
        server.addPlayer("Other");
        runAll(player);
    }

    @Test
    void consoleCanRunEverything() {
        server.addPlayer("Other");
        runAll(server.getConsoleSender());
    }

    @Test
    void normalPlayersCanRunEverything() {
        PlayerMock player = server.addPlayer("Player");
        server.addPlayer("Other");
        runAll(player);
    }

    private void runAll(CommandSender sender) {
        Set<String> commands = plugin.getDescription().getCommands().keySet();
        commands.forEach(command -> run(sender, command, 0));
        assertTrue(executed > commands.size() * 5, "only " + executed + " commands were run");
    }

    private void run(CommandSender sender, String line, int arguments) {
        execute(sender, line);
        if (arguments >= FOLLOWED_SUGGESTIONS.length) {
            return;
        }
        List<String> suggestions = server.getCommandMap().tabComplete(sender, line + " ");
        Set<String> followed = new LinkedHashSet<>(suggestions == null ? List.of() : suggestions);
        followed.removeIf(String::isBlank);
        NONSENSE.stream().filter(argument -> !followed.contains(argument))
                .forEach(argument -> execute(sender, line + " " + argument));
        // Last ones first, because the first ones are often those that stop or delete things.
        new ArrayList<>(followed).reversed().stream().limit(FOLLOWED_SUGGESTIONS[arguments])
                .forEach(argument -> run(sender, line + " " + argument, arguments + 1));
    }

    private void execute(CommandSender sender, String line) {
        executed++;
        try {
            server.dispatchCommand(sender, line);
            server.getScheduler().performOneTick();
        } catch (RuntimeException ex) {
            throw new AssertionError("/" + line, ex);
        }
    }
}
