package pl.dailyquests;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DragonFightStoreTest {
    private static final UUID WORLD = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID DRAGON = UUID.fromString("22222222-2222-3333-4444-555555555555");
    private static final UUID FIRST = UUID.fromString("33333333-2222-3333-4444-555555555555");
    private static final UUID SECOND = UUID.fromString("44444444-2222-3333-4444-555555555555");
    private static final Instant START = Instant.parse("2026-12-13T10:00:00.123456789Z");
    private static final Instant DEATH = Instant.parse("2026-12-13T10:05:21.987654321Z");
    private static final DragonFightStore.EggLocation LOCATION = new DragonFightStore.EggLocation(WORLD, 12.5, 65.25, -44.75);
    private final Logger logger = Logger.getLogger("dragon-store-test");
    @TempDir Path temp;
    private Connection db;
    private DragonFightStore store;

    @BeforeEach void connect() throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("dailyquests.db"));
        DragonFightStore.initialize(db);
        store = new DragonFightStore(db, logger);
    }
    @AfterEach void close() throws SQLException { db.close(); }

    @Test void firstFightStartsAtLevelOneAndRetainsItsHealthAcrossReloadAndRestart() throws SQLException {
        DragonFightStore.Fight fight = begin(DRAGON);
        assertEquals(1, fight.level());
        assertEquals(200.0, fight.maxHealth());
        assertEquals(START, fight.startedAt());
        assertEquals(0, store.completedKills(WORLD));
        assertEquals(fight, store.begin(WORLD, "renamed-world", DRAGON, level -> { fail("Existing HP must not be rerolled"); return 0; }, DEATH));
        restart();
        assertEquals(Optional.of(fight), store.activeFight(DRAGON));
        assertEquals(fight, store.begin(WORLD, "other-name", DRAGON, level -> 900, DEATH));
    }

    @Test void oneDeathAdvancesNextFightAndDuplicateDeathDoesNotAdvanceAgain() throws SQLException {
        DragonFightStore.Fight first = begin(DRAGON);
        DragonFightStore.KillRecord killed = finish(DRAGON);
        assertEquals(1, killed.level());
        assertEquals(1, store.completedKills(WORLD));
        assertTrue(store.activeFight(DRAGON).isEmpty());
        assertTrue(store.finish(DRAGON, DEATH.plusSeconds(5), LOCATION).isEmpty());
        assertEquals(first, store.begin(WORLD, "world_the_end", DRAGON, level -> 999, DEATH));
        assertTrue(store.activeFight(DRAGON).isEmpty(), "begin must not reopen an already finished dragon");
        assertTrue(store.finish(DRAGON, DEATH.plusSeconds(10), LOCATION).isEmpty());
        assertEquals(1, store.completedKills(WORLD));
        UUID next = UUID.randomUUID();
        DragonFightStore.Fight second = begin(next);
        assertEquals(2, second.level());
        assertEquals(250.0, second.maxHealth());
        finish(next);
        assertEquals(3, begin(UUID.randomUUID()).level());
        assertEquals(2, store.completedKills(WORLD));
    }

    @Test void worldsHaveIndependentLevelsButEggNumbersAreGlobal() throws SQLException {
        begin(DRAGON);
        long firstEgg = finish(DRAGON).eggNumber();
        UUID otherWorld = UUID.randomUUID(), otherDragon = UUID.randomUUID();
        DragonFightStore.Fight fight = store.begin(otherWorld, "second_end", otherDragon, level -> 320 + 10 * (level - 1), START);
        assertEquals(1, fight.level());
        assertEquals(320, fight.maxHealth());
        long secondEgg = store.finish(otherDragon, DEATH, new DragonFightStore.EggLocation(otherWorld, 0, 80, 0)).orElseThrow().eggNumber();
        assertEquals(firstEgg + 1, secondEgg);
        assertEquals(1, store.completedKills(WORLD));
        assertEquals(1, store.completedKills(otherWorld));
        assertEquals(0, store.completedKills(UUID.randomUUID()));
    }

    @Test void attributedDamageAccumulatesByUuidAndUsesAssignedDamageAsPercentageDenominator() throws SQLException {
        begin(DRAGON);
        assertTrue(store.recordDamage(DRAGON, FIRST, "OldName", 20.25));
        assertTrue(store.recordDamage(DRAGON, FIRST, "NewName", 29.75));
        assertTrue(store.recordDamage(DRAGON, SECOND, "Second", 50));
        DragonFightStore.KillRecord killed = finish(DRAGON);
        assertEquals(200, killed.maxHealth());
        assertEquals(100, killed.totalDamage());
        assertEquals(2, killed.participants().size());
        assertEquals(new DragonFightStore.Participant(FIRST, "NewName", 50, 50), participant(killed, FIRST));
        assertEquals(new DragonFightStore.Participant(SECOND, "Second", 50, 50), participant(killed, SECOND));
        assertEquals(100, killed.participants().stream().mapToDouble(DragonFightStore.Participant::percent).sum(), 1e-10);
    }

    @Test void noPlayerDamageStillCreatesOneKillAndPendingEggWithoutInventedParticipants() throws SQLException {
        begin(DRAGON);
        DragonFightStore.KillRecord killed = finish(DRAGON);
        assertEquals(0, killed.totalDamage());
        assertTrue(killed.participants().isEmpty());
        assertEquals(List.of(killed), store.pendingEggs());
        assertEquals(1, store.completedKills(WORLD));
    }

    @Test void restartPreservesDamageBeforeDeathAndExactHistoryAfterDeath() throws SQLException {
        begin(DRAGON);
        store.recordDamage(DRAGON, FIRST, "Gracz", 1.25);
        restart();
        store.recordDamage(DRAGON, FIRST, "Gracz", 0.75);
        store.recordDamage(DRAGON, SECOND, "Drugi", 2.0);
        DragonFightStore.KillRecord killed = finish(DRAGON);
        restart();
        assertEquals(Optional.of(killed), store.findKillByDragonId(DRAGON));
        assertEquals(Optional.of(killed), store.findKillByEggNumber(killed.eggNumber()));
        assertEquals(DEATH, killed.killedAt());
        assertEquals(LOCATION, killed.eggLocation());
        assertEquals(4, killed.totalDamage());
        assertEquals(50, participant(killed, FIRST).percent());
        assertEquals(1, store.completedKills(WORLD));
        assertTrue(store.finish(DRAGON, DEATH, LOCATION).isEmpty());
    }

    @Test void historyIsAnImmutableSnapshotAndLateDamageIsIgnored() throws SQLException {
        begin(DRAGON);
        store.recordDamage(DRAGON, FIRST, "Before", 30);
        DragonFightStore.KillRecord killed = finish(DRAGON);
        assertFalse(store.recordDamage(DRAGON, FIRST, "After", 90));
        assertFalse(store.recordDamage(DRAGON, SECOND, "Other", 50));
        assertThrows(UnsupportedOperationException.class, () -> killed.participants().clear());
        execute("DELETE FROM dq_dragon_damage");
        assertEquals(Optional.of(killed), store.findKillByEggNumber(killed.eggNumber()), "History must not depend on mutable active damage rows");
    }

    @Test void cancelledOrPostponedEggDeliveryRemainsPendingAfterRestart() throws SQLException {
        begin(DRAGON);
        DragonFightStore.KillRecord killed = finish(DRAGON);
        // A cancelled spawn does not call markEggDelivered.
        assertEquals(List.of(killed), store.pendingEggs());
        restart();
        assertEquals(List.of(killed), store.pendingEggs());
        assertTrue(store.markEggDelivered(killed.eggNumber()));
        assertFalse(store.markEggDelivered(killed.eggNumber()));
        assertTrue(store.pendingEggs().isEmpty());
        restart();
        assertTrue(store.pendingEggs().isEmpty());
        assertEquals(Optional.of(killed), store.findKillByEggNumber(killed.eggNumber()));
    }

    @Test void failedEggAcknowledgementLeavesTheOriginalPendingRecordForRetry() throws SQLException {
        begin(DRAGON);
        DragonFightStore.KillRecord killed = finish(DRAGON);
        execute("CREATE TRIGGER reject_delivery BEFORE UPDATE OF egg_delivered ON dq_dragon_kills BEGIN SELECT RAISE(FAIL,'delivery failed'); END");
        assertThrows(SQLException.class, () -> store.markEggDelivered(killed.eggNumber()));
        assertEquals(List.of(killed), store.pendingEggs());
        assertEquals(1, store.completedKills(WORLD));
        execute("DROP TRIGGER reject_delivery");
        assertTrue(store.markEggDelivered(killed.eggNumber()));
        assertTrue(store.pendingEggs().isEmpty());
    }

    @Test void partialDamageWriteFailureRollsBackBothFightTotalAndPlayerData() throws SQLException {
        begin(DRAGON);
        store.recordDamage(DRAGON, FIRST, "First", 10);
        execute("CREATE TRIGGER reject_damage BEFORE UPDATE ON dq_dragon_damage BEGIN SELECT RAISE(FAIL,'damage failed'); END");
        assertThrows(SQLException.class, () -> store.recordDamage(DRAGON, FIRST, "Changed", 100));
        execute("DROP TRIGGER reject_damage");
        store.recordDamage(DRAGON, SECOND, "Second", 20);
        DragonFightStore.KillRecord killed = finish(DRAGON);
        assertEquals(30, killed.totalDamage());
        assertEquals(10, participant(killed, FIRST).damage());
        assertEquals("First", participant(killed, FIRST).name());
        assertTrue(db.getAutoCommit());
    }

    @Test void participantHistoryFailureRollsBackKillNumberProgressAndPendingEgg() throws SQLException {
        begin(DRAGON);
        store.recordDamage(DRAGON, FIRST, "First", 20);
        execute("CREATE TRIGGER reject_participant BEFORE INSERT ON dq_dragon_kill_participants BEGIN SELECT RAISE(FAIL,'history failed'); END");
        assertThrows(SQLException.class, () -> store.finish(DRAGON, DEATH, LOCATION));
        assertEquals(0, store.completedKills(WORLD));
        assertTrue(store.activeFight(DRAGON).isPresent());
        assertTrue(store.findKillByDragonId(DRAGON).isEmpty());
        assertTrue(store.pendingEggs().isEmpty());
        assertEquals(1, scalar("SELECT COUNT(*) FROM dq_dragon_damage"));
        execute("DROP TRIGGER reject_participant");
        DragonFightStore.KillRecord killed = finish(DRAGON);
        assertEquals(1, killed.eggNumber());
        assertEquals(20, killed.totalDamage());
        assertEquals(1, store.completedKills(WORLD));
    }

    @Test void deferredCommitFailureRollsBackTheEntireFinishedFight() throws SQLException {
        begin(DRAGON);
        store.recordDamage(DRAGON, FIRST, "First", 20);
        execute("PRAGMA foreign_keys=ON");
        execute("CREATE TABLE finish_owner(id INTEGER PRIMARY KEY)");
        execute("CREATE TABLE finish_guard(id INTEGER REFERENCES finish_owner(id) DEFERRABLE INITIALLY DEFERRED)");
        execute("CREATE TRIGGER defer_finish AFTER INSERT ON dq_dragon_kills BEGIN INSERT INTO finish_guard VALUES(1); END");
        assertThrows(SQLException.class, () -> store.finish(DRAGON, DEATH, LOCATION));
        assertTrue(db.getAutoCommit());
        assertEquals(0, store.completedKills(WORLD));
        assertTrue(store.activeFight(DRAGON).isPresent());
        assertTrue(store.findKillByDragonId(DRAGON).isEmpty());
        assertTrue(store.pendingEggs().isEmpty());
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_dragon_kill_participants"));
        execute("INSERT INTO finish_owner VALUES(1)");
        assertEquals(20, finish(DRAGON).totalDamage());
        assertEquals(1, store.completedKills(WORLD));
    }

    @Test void failedRollbackDoesNotEnableAutoCommitOrCommitAnUnfinishedKill() throws SQLException {
        begin(DRAGON);
        execute("CREATE TRIGGER reject_finish BEFORE UPDATE OF finished ON dq_dragon_fights BEGIN SELECT RAISE(FAIL,'finish failed'); END");
        Connection failing = spy(db);
        doThrow(new SQLException("rollback failed")).when(failing).rollback();
        DragonFightStore checked = new DragonFightStore(failing, logger);
        assertThrows(SQLException.class, () -> checked.finish(DRAGON, DEATH, LOCATION));
        verify(failing, never()).setAutoCommit(true);
        assertFalse(db.getAutoCommit());
        assertThrows(SQLException.class, () -> checked.markEggDelivered(1));
        db.rollback(); db.setAutoCommit(true);
        assertEquals(0, store.completedKills(WORLD));
        assertTrue(store.findKillByDragonId(DRAGON).isEmpty());
        assertTrue(store.activeFight(DRAGON).isPresent());
    }

    @Test void failedConnectionCleanupAfterCommitStillReturnsTheDurableResult() throws SQLException {
        begin(DRAGON);
        Connection failing = spy(db);
        doThrow(new SQLException("cleanup failed")).when(failing).setAutoCommit(true);
        DragonFightStore checked = new DragonFightStore(failing, logger);
        DragonFightStore.KillRecord killed = checked.finish(DRAGON, DEATH, LOCATION).orElseThrow();
        assertEquals(1, store.completedKills(WORLD));
        assertEquals(Optional.of(killed), store.findKillByDragonId(DRAGON));
        assertEquals(List.of(killed), store.pendingEggs());
        db.setAutoCommit(true);
        assertTrue(store.finish(DRAGON, DEATH, LOCATION).isEmpty());
    }

    @Test void mutatingOperationsRefuseAnotherTransactionsOwnership() throws SQLException {
        begin(DRAGON);
        db.setAutoCommit(false);
        assertThrows(SQLException.class, () -> DragonFightStore.initialize(db));
        assertThrows(SQLException.class, () -> begin(UUID.randomUUID()));
        assertThrows(SQLException.class, () -> store.recordDamage(DRAGON, FIRST, "Player", 1));
        assertThrows(SQLException.class, () -> store.finish(DRAGON, DEATH, LOCATION));
        assertThrows(SQLException.class, () -> store.markEggDelivered(1));
        assertFalse(db.getAutoCommit());
        db.rollback(); db.setAutoCommit(true);
        assertEquals(0, store.completedKills(WORLD));
        assertTrue(store.activeFight(DRAGON).isPresent());
    }

    @Test void unknownDragonsAndEggsCannotCreateHistoryOrAcknowledgeAnything() throws SQLException {
        assertTrue(store.activeFight(DRAGON).isEmpty());
        assertFalse(store.recordDamage(DRAGON, FIRST, "Player", 5));
        assertTrue(store.finish(DRAGON, DEATH, LOCATION).isEmpty());
        assertTrue(store.findKillByDragonId(DRAGON).isEmpty());
        assertTrue(store.findKillByEggNumber(1).isEmpty());
        assertTrue(store.findKillByEggNumber(-1).isEmpty());
        assertFalse(store.markEggDelivered(1));
        assertFalse(store.markEggDelivered(0));
        assertTrue(store.pendingEggs().isEmpty());
        assertEquals(0, store.completedKills(WORLD));
    }

    @Test void invalidHealthDamageOrCoordinatesNeverProduceNanState() throws SQLException {
        for (double health : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class,
                    () -> store.begin(WORLD, "world", DRAGON, level -> health, START));
        }
        assertTrue(store.activeFight(DRAGON).isEmpty());
        assertEquals(0, scalar("SELECT COUNT(*) FROM dq_dragon_worlds"));
        begin(DRAGON);
        for (double damage : new double[] {-1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> store.recordDamage(DRAGON, FIRST, "Player", damage));
        }
        assertFalse(store.recordDamage(DRAGON, FIRST, "Player", 0));
        assertThrows(IllegalArgumentException.class, () -> new DragonFightStore.EggLocation(WORLD, Double.NaN, 0, 0));
        assertEquals(0, finish(DRAGON).totalDamage());
    }

    @Test void damageOverflowIsRejectedWithoutReplacingThePreviousFiniteContribution() throws SQLException {
        begin(DRAGON);
        store.recordDamage(DRAGON, FIRST, "First", Double.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> store.recordDamage(DRAGON, SECOND, "Second", Double.MAX_VALUE));
        DragonFightStore.KillRecord killed = finish(DRAGON);
        assertEquals(Double.MAX_VALUE, killed.totalDamage());
        assertEquals(1, killed.participants().size());
        assertEquals(100, killed.participants().getFirst().percent());
    }

    @Test void schemaInitializationIsRepeatableAndPreservesUnrelatedPlayerData() throws SQLException {
        execute("CREATE TABLE existing_wallet(uuid TEXT PRIMARY KEY,stars INTEGER)");
        execute("INSERT INTO existing_wallet VALUES('player',77)");
        begin(DRAGON); store.recordDamage(DRAGON, FIRST, "First", 12.5);
        DragonFightStore.KillRecord killed = finish(DRAGON);
        DragonFightStore.initialize(db);
        assertEquals(77, scalar("SELECT stars FROM existing_wallet"));
        assertEquals(Optional.of(killed), store.findKillByDragonId(DRAGON));
        assertEquals(1, store.completedKills(WORLD));
        assertEquals(List.of(killed), store.pendingEggs());
    }

    @Test void aSchemaErrorRollsBackNewTablesWithoutDestroyingTheExistingDatabase() throws SQLException {
        try (Connection other = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            try (Statement statement = other.createStatement()) {
                statement.executeUpdate("CREATE TABLE dq_dragon_fights(valuable TEXT)");
                statement.executeUpdate("INSERT INTO dq_dragon_fights VALUES('preserve')");
            }
            assertThrows(SQLException.class, () -> DragonFightStore.initialize(other));
            assertTrue(other.getAutoCommit());
            try (Statement query = other.createStatement(); ResultSet result = query.executeQuery("SELECT valuable FROM dq_dragon_fights")) {
                assertTrue(result.next()); assertEquals("preserve", result.getString(1));
            }
            try (Statement query = other.createStatement(); ResultSet result = query.executeQuery("SELECT COUNT(*) FROM sqlite_master WHERE name='dq_dragon_worlds'")) {
                assertTrue(result.next()); assertEquals(0, result.getInt(1));
            }
        }
    }

    @Test void lookupRetainsNamesWithSqlPunctuationAsPlainData() throws SQLException {
        String worldName = "end'; DROP TABLE dq_dragon_worlds; --";
        String name = "O'Player";
        store.begin(WORLD, worldName, DRAGON, level -> 200, START);
        store.recordDamage(DRAGON, FIRST, name, 5);
        DragonFightStore.KillRecord killed = finish(DRAGON);
        assertEquals(worldName, killed.worldName());
        assertEquals(name, killed.participants().getFirst().name());
        assertEquals(1, store.completedKills(WORLD));
    }

    private DragonFightStore.Fight begin(UUID dragon) throws SQLException {
        return store.begin(WORLD, "world_the_end", dragon, level -> 200 + 50.0 * (level - 1), START);
    }
    private DragonFightStore.KillRecord finish(UUID dragon) throws SQLException {
        return store.finish(dragon, DEATH, LOCATION).orElseThrow();
    }
    private void restart() throws SQLException {
        db.close();
        db = DriverManager.getConnection("jdbc:sqlite:" + temp.resolve("dailyquests.db"));
        DragonFightStore.initialize(db);
        store = new DragonFightStore(db, logger);
    }
    private static DragonFightStore.Participant participant(DragonFightStore.KillRecord killed, UUID uuid) {
        return killed.participants().stream().filter(participant -> participant.playerId().equals(uuid)).findFirst().orElseThrow();
    }
    private void execute(String sql) throws SQLException { try (Statement statement = db.createStatement()) { statement.executeUpdate(sql); } }
    private int scalar(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet rows = statement.executeQuery(sql)) { assertTrue(rows.next()); return rows.getInt(1); }
    }
}
