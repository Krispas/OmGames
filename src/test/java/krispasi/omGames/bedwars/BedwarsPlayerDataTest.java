package krispasi.omGames.bedwars;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.DatabaseTest;
import krispasi.omGames.bedwars.karma.BedwarsKarmaService;
import krispasi.omGames.bedwars.shop.QuickBuyService;
import krispasi.omGames.bedwars.stats.BedwarsStatsService;
import krispasi.omGames.bedwars.timecapsule.TimeCapsuleQueueType;
import krispasi.omGames.bedwars.timecapsule.TimeCapsuleService;
import org.junit.jupiter.api.Test;

class BedwarsPlayerDataTest extends DatabaseTest {
    private final UUID player = UUID.randomUUID();

    @Test
    void statsSurviveRestart() {
        BedwarsStatsService stats = loadStats();
        stats.addKill(player);
        stats.addKill(player);
        stats.addWin(player);
        stats.shutdown();
        reopenDatabase();
        stats = loadStats();
        stats.addKill(player);
        assertEquals(3, stats.getStats(player).getKills());
        assertEquals(1, stats.getStats(player).getWins());
        assertEquals(0, stats.getStats(UUID.randomUUID()).getKills());
    }

    @Test
    void killsDuringDatabaseFailureAreNotLostAndDoNotEraseTheRest() {
        BedwarsStatsService stats = loadStats();
        stats.addKill(player);
        stats.addKill(player);
        stats.shutdown();
        stats.addKill(player);
        stats.load();
        assertEquals(3, stats.getStats(player).getKills());
    }

    @Test
    void karmaAddsUpAndIsSpent() {
        BedwarsKarmaService karma = new BedwarsKarmaService(plugin, database);
        karma.load();
        karma.addPermanentKarma(player, 5);
        karma.addPermanentKarma(player, 2);
        karma.shutdown();
        reopenDatabase();
        karma = new BedwarsKarmaService(plugin, database);
        karma.load();
        assertEquals(7, karma.getPermanentKarma(player));
        karma.spendPermanentKarma(player, 7);
        assertEquals(0, karma.getPermanentKarma(player));
    }

    @Test
    void quickBuySurvivesRestart() {
        QuickBuyService quickBuy = new QuickBuyService(plugin, database);
        quickBuy.load();
        quickBuy.setQuickBuySlot(player, 20, "wool");
        quickBuy.setQuickBuySlot(player, 21, "tnt");
        quickBuy.removeQuickBuySlot(player, 21);
        var expected = quickBuy.getQuickBuy(player);
        quickBuy.shutdown();
        reopenDatabase();
        quickBuy = new QuickBuyService(plugin, database);
        quickBuy.load();
        assertEquals("wool", quickBuy.getQuickBuy(player).get(20));
        assertEquals(expected, quickBuy.getQuickBuy(player));
    }

    @Test
    void timeCapsuleIsHandedOutOnlyOnce() {
        TimeCapsuleService capsules = new TimeCapsuleService(plugin, database);
        capsules.load();
        for (int i = 0; i < 6; i++) {
            assertTrue(capsules.saveCapsule(TimeCapsuleQueueType.NORMAL, player, "capsule " + i));
        }
        Set<String> claimed = new HashSet<>();
        for (int i = 0; i < 3; i++) {
            capsules.claimRandomCapsules(TimeCapsuleQueueType.NORMAL, 2)
                    .forEach(capsule -> assertTrue(claimed.add(capsule.contentsBase64())));
        }
        assertEquals(6, claimed.size());
        assertTrue(capsules.getCurrentCapsulesByCreator(player).isEmpty());
        assertTrue(capsules.claimRandomCapsules(TimeCapsuleQueueType.NORMAL, 2).isEmpty());
    }

    @Test
    void everyoneGetsCapsuleWhenThereAreTooFew() {
        TimeCapsuleService capsules = new TimeCapsuleService(plugin, database);
        capsules.load();
        capsules.saveCapsule(TimeCapsuleQueueType.NORMAL, player, "capsule");
        assertEquals(3, capsules.claimRandomCapsules(TimeCapsuleQueueType.NORMAL, 3).size());
    }

    private BedwarsStatsService loadStats() {
        BedwarsStatsService stats = new BedwarsStatsService(plugin, database);
        stats.load();
        return stats;
    }
}
