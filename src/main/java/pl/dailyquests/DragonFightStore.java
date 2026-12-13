package pl.dailyquests;

import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.function.IntToDoubleFunction;
import java.util.logging.Logger;

/** Durable dragon progression, attributed damage and numbered egg deliveries. */
final class DragonFightStore {
    record Fight(UUID dragonId, UUID worldId, String worldName, int level, double maxHealth, Instant startedAt) { }
    record Participant(UUID playerId, String name, double damage, double percent) { }
    record EggLocation(UUID worldId, double x, double y, double z) {
        EggLocation {
            Objects.requireNonNull(worldId, "worldId");
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
                throw new IllegalArgumentException("Pozycja jajka musi być skończona");
        }
    }
    record KillRecord(UUID dragonId, UUID worldId, String worldName, int level, double maxHealth,
                      long eggNumber, Instant killedAt, double totalDamage, List<Participant> participants,
                      EggLocation eggLocation) {
        KillRecord { participants = List.copyOf(participants); }
    }

    private record FightState(Fight fight, boolean finished, double damage) { }
    private record Damage(UUID playerId, String name, double amount) { }
    @FunctionalInterface private interface Work<T> { T run() throws SQLException; }
    private final Connection db;
    private final Logger logger;

    DragonFightStore(Connection db, Logger logger) {
        this.db = Objects.requireNonNull(db, "db");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    static void initialize(Connection db) throws SQLException {
        DragonFightStore schema = new DragonFightStore(db, Logger.getLogger(DragonFightStore.class.getName()));
        schema.transaction(() -> {
            try (Statement statement = db.createStatement()) {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS dq_dragon_worlds (world_uuid TEXT PRIMARY KEY, completed_kills INTEGER NOT NULL DEFAULT 0 CHECK(completed_kills>=0))");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS dq_dragon_fights (dragon_uuid TEXT PRIMARY KEY, world_uuid TEXT NOT NULL, world_name TEXT NOT NULL, level INTEGER NOT NULL CHECK(level>0), max_health REAL NOT NULL CHECK(max_health>0), started_at TEXT NOT NULL, finished INTEGER NOT NULL DEFAULT 0 CHECK(finished IN (0,1)), total_damage REAL NOT NULL DEFAULT 0 CHECK(total_damage>=0))");
                statement.executeUpdate("CREATE INDEX IF NOT EXISTS dq_dragon_fights_world ON dq_dragon_fights(world_uuid,finished)");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS dq_dragon_damage (dragon_uuid TEXT NOT NULL, player_uuid TEXT NOT NULL, player_name TEXT NOT NULL, damage REAL NOT NULL CHECK(damage>0), PRIMARY KEY(dragon_uuid,player_uuid))");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS dq_dragon_kills (egg_number INTEGER PRIMARY KEY AUTOINCREMENT, dragon_uuid TEXT NOT NULL UNIQUE, world_uuid TEXT NOT NULL, world_name TEXT NOT NULL, level INTEGER NOT NULL, max_health REAL NOT NULL, killed_at TEXT NOT NULL, total_damage REAL NOT NULL, egg_world_uuid TEXT NOT NULL, egg_x REAL NOT NULL, egg_y REAL NOT NULL, egg_z REAL NOT NULL, egg_delivered INTEGER NOT NULL DEFAULT 0 CHECK(egg_delivered IN (0,1)))");
                statement.executeUpdate("CREATE INDEX IF NOT EXISTS dq_dragon_kills_pending ON dq_dragon_kills(egg_delivered,egg_number)");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS dq_dragon_kill_participants (egg_number INTEGER NOT NULL, player_uuid TEXT NOT NULL, player_name TEXT NOT NULL, damage REAL NOT NULL CHECK(damage>0), PRIMARY KEY(egg_number,player_uuid))");
            }
            return null;
        });
    }

    Fight begin(UUID worldId, String worldName, UUID dragonId, IntToDoubleFunction healthForLevel, Instant now)
            throws SQLException {
        Objects.requireNonNull(worldId, "worldId");
        Objects.requireNonNull(dragonId, "dragonId");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(healthForLevel, "healthForLevel");
        requireName(worldName);
        return transaction(() -> {
            Optional<FightState> existing = fightState(dragonId);
            if (existing.isPresent()) return existing.get().fight();
            long completed = completedKills(worldId);
            if (completed >= Integer.MAX_VALUE) throw new SQLException("Przekroczono zakres poziomów smoka");
            int level = (int) completed + 1;
            double health = healthForLevel.applyAsDouble(level);
            if (!Double.isFinite(health) || health <= 0) throw new IllegalArgumentException("Maksymalne HP smoka musi być dodatnie i skończone");
            try (PreparedStatement world = db.prepareStatement("INSERT OR IGNORE INTO dq_dragon_worlds(world_uuid,completed_kills) VALUES(?,0)")) {
                world.setString(1, worldId.toString()); world.executeUpdate();
            }
            try (PreparedStatement insert = db.prepareStatement(
                    "INSERT INTO dq_dragon_fights(dragon_uuid,world_uuid,world_name,level,max_health,started_at) VALUES(?,?,?,?,?,?)")) {
                insert.setString(1, dragonId.toString()); insert.setString(2, worldId.toString()); insert.setString(3, worldName);
                insert.setInt(4, level); insert.setDouble(5, health); insert.setString(6, now.toString()); insert.executeUpdate();
            }
            return new Fight(dragonId, worldId, worldName, level, health, now);
        });
    }

    Optional<Fight> activeFight(UUID dragonId) throws SQLException {
        return fightState(Objects.requireNonNull(dragonId, "dragonId"))
                .filter(state -> !state.finished()).map(FightState::fight);
    }

    long completedKills(UUID worldId) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT completed_kills FROM dq_dragon_worlds WHERE world_uuid=?")) {
            query.setString(1, Objects.requireNonNull(worldId, "worldId").toString());
            try (ResultSet rows = query.executeQuery()) { return rows.next() ? rows.getLong(1) : 0L; }
        }
    }

    boolean recordDamage(UUID dragonId, UUID playerId, String name, double effectiveDamage) throws SQLException {
        Objects.requireNonNull(dragonId, "dragonId");
        Objects.requireNonNull(playerId, "playerId");
        requireName(name);
        if (!Double.isFinite(effectiveDamage) || effectiveDamage < 0)
            throw new IllegalArgumentException("Przypisane obrażenia muszą być nieujemne i skończone");
        if (effectiveDamage == 0) return false;
        return transaction(() -> {
            Optional<FightState> current = fightState(dragonId);
            if (current.isEmpty() || current.get().finished()) return false;
            double total = current.get().damage() + effectiveDamage;
            if (!Double.isFinite(total)) throw new IllegalArgumentException("Suma obrażeń przekracza obsługiwany zakres");
            double previous = 0;
            try (PreparedStatement query = db.prepareStatement("SELECT damage FROM dq_dragon_damage WHERE dragon_uuid=? AND player_uuid=?")) {
                query.setString(1, dragonId.toString()); query.setString(2, playerId.toString());
                try (ResultSet rows = query.executeQuery()) { if (rows.next()) previous = rows.getDouble(1); }
            }
            double playerTotal = previous + effectiveDamage;
            if (!Double.isFinite(playerTotal)) throw new IllegalArgumentException("Suma obrażeń gracza przekracza obsługiwany zakres");
            try (PreparedStatement update = db.prepareStatement("UPDATE dq_dragon_fights SET total_damage=? WHERE dragon_uuid=? AND finished=0")) {
                update.setDouble(1, total); update.setString(2, dragonId.toString());
                if (update.executeUpdate() != 1) throw new SQLException("Walka smoka została już zakończona");
            }
            try (PreparedStatement update = db.prepareStatement(
                    "INSERT INTO dq_dragon_damage(dragon_uuid,player_uuid,player_name,damage) VALUES(?,?,?,?) "
                            + "ON CONFLICT(dragon_uuid,player_uuid) DO UPDATE SET player_name=excluded.player_name,damage=excluded.damage")) {
                update.setString(1, dragonId.toString()); update.setString(2, playerId.toString());
                update.setString(3, name); update.setDouble(4, playerTotal); update.executeUpdate();
            }
            return true;
        });
    }

    Optional<KillRecord> finish(UUID dragonId, Instant killedAt, EggLocation eggLocation) throws SQLException {
        Objects.requireNonNull(dragonId, "dragonId");
        Objects.requireNonNull(killedAt, "killedAt");
        Objects.requireNonNull(eggLocation, "eggLocation");
        return transaction(() -> {
            Optional<FightState> state = fightState(dragonId);
            if (state.isEmpty() || state.get().finished()) return Optional.empty();
            Fight fight = state.get().fight();
            List<Damage> damage = activeDamage(dragonId);
            double totalDamage = damage.stream().mapToDouble(Damage::amount).sum();
            if (!Double.isFinite(totalDamage)) throw new SQLException("Nieprawidłowa suma obrażeń uczestników walki");
            try (PreparedStatement insert = db.prepareStatement(
                    "INSERT INTO dq_dragon_kills(dragon_uuid,world_uuid,world_name,level,max_health,killed_at,total_damage,egg_world_uuid,egg_x,egg_y,egg_z) VALUES(?,?,?,?,?,?,?,?,?,?,?)")) {
                insert.setString(1, fight.dragonId().toString()); insert.setString(2, fight.worldId().toString());
                insert.setString(3, fight.worldName()); insert.setInt(4, fight.level()); insert.setDouble(5, fight.maxHealth());
                insert.setString(6, killedAt.toString()); insert.setDouble(7, totalDamage);
                insert.setString(8, eggLocation.worldId().toString()); insert.setDouble(9, eggLocation.x());
                insert.setDouble(10, eggLocation.y()); insert.setDouble(11, eggLocation.z()); insert.executeUpdate();
            }
            long eggNumber;
            try (PreparedStatement query = db.prepareStatement("SELECT egg_number FROM dq_dragon_kills WHERE dragon_uuid=?")) {
                query.setString(1, dragonId.toString());
                try (ResultSet rows = query.executeQuery()) {
                    if (!rows.next()) throw new SQLException("Nie zapisano numeru jajka smoka");
                    eggNumber = rows.getLong(1);
                }
            }
            try (PreparedStatement insert = db.prepareStatement(
                    "INSERT INTO dq_dragon_kill_participants(egg_number,player_uuid,player_name,damage) VALUES(?,?,?,?)")) {
                for (Damage participant : damage) {
                    insert.setLong(1, eggNumber); insert.setString(2, participant.playerId().toString());
                    insert.setString(3, participant.name()); insert.setDouble(4, participant.amount()); insert.executeUpdate();
                }
            }
            try (PreparedStatement update = db.prepareStatement(
                    "UPDATE dq_dragon_worlds SET completed_kills=completed_kills+1 WHERE world_uuid=? AND completed_kills<9223372036854775807")) {
                update.setString(1, fight.worldId().toString());
                if (update.executeUpdate() != 1) throw new SQLException("Nie zaktualizowano licznika zabitych smoków");
            }
            try (PreparedStatement update = db.prepareStatement("UPDATE dq_dragon_fights SET finished=1 WHERE dragon_uuid=? AND finished=0")) {
                update.setString(1, dragonId.toString());
                if (update.executeUpdate() != 1) throw new SQLException("Walka smoka została już zakończona");
            }
            return Optional.of(new KillRecord(fight.dragonId(), fight.worldId(), fight.worldName(), fight.level(),
                    fight.maxHealth(), eggNumber, killedAt, totalDamage, participants(damage, totalDamage), eggLocation));
        });
    }

    Optional<KillRecord> findKillByDragonId(UUID dragonId) throws SQLException {
        return findKill("dragon_uuid", Objects.requireNonNull(dragonId, "dragonId").toString());
    }

    Optional<KillRecord> findKillByEggNumber(long eggNumber) throws SQLException {
        return eggNumber <= 0 ? Optional.empty() : findKill("egg_number", eggNumber);
    }

    List<KillRecord> pendingEggs() throws SQLException {
        List<Long> numbers = new ArrayList<>();
        try (PreparedStatement query = db.prepareStatement("SELECT egg_number FROM dq_dragon_kills WHERE egg_delivered=0 ORDER BY egg_number");
             ResultSet rows = query.executeQuery()) {
            while (rows.next()) numbers.add(rows.getLong(1));
        }
        List<KillRecord> result = new ArrayList<>();
        for (long number : numbers) result.add(findKillByEggNumber(number)
                .orElseThrow(() -> new SQLException("Nie znaleziono historii oczekującego jajka " + number)));
        return List.copyOf(result);
    }

    boolean markEggDelivered(long eggNumber) throws SQLException {
        if (eggNumber <= 0) return false;
        return transaction(() -> {
            try (PreparedStatement update = db.prepareStatement("UPDATE dq_dragon_kills SET egg_delivered=1 WHERE egg_number=? AND egg_delivered=0")) {
                update.setLong(1, eggNumber);
                return update.executeUpdate() == 1;
            }
        });
    }

    private Optional<FightState> fightState(UUID dragonId) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT world_uuid,world_name,level,max_health,started_at,finished,total_damage FROM dq_dragon_fights WHERE dragon_uuid=?")) {
            query.setString(1, dragonId.toString());
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next()) return Optional.empty();
                try {
                    Fight fight = new Fight(dragonId, UUID.fromString(rows.getString(1)), rows.getString(2),
                            rows.getInt(3), rows.getDouble(4), Instant.parse(rows.getString(5)));
                    return Optional.of(new FightState(fight, rows.getInt(6) == 1, rows.getDouble(7)));
                } catch (RuntimeException ex) { throw new SQLException("Nieprawidłowy zapis walki smoka", ex); }
            }
        }
    }

    private List<Damage> activeDamage(UUID dragonId) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT player_uuid,player_name,damage FROM dq_dragon_damage WHERE dragon_uuid=? ORDER BY damage DESC,player_uuid")) {
            query.setString(1, dragonId.toString());
            try (ResultSet rows = query.executeQuery()) { return readDamage(rows); }
        }
    }

    private Optional<KillRecord> findKill(String column, Object value) throws SQLException {
        // The column is selected exclusively by the two typed lookup methods above.
        try (PreparedStatement query = db.prepareStatement("SELECT dragon_uuid,world_uuid,world_name,level,max_health,egg_number,killed_at,total_damage,egg_world_uuid,egg_x,egg_y,egg_z FROM dq_dragon_kills WHERE " + column + "=?")) {
            query.setObject(1, value);
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next()) return Optional.empty();
                long eggNumber = rows.getLong("egg_number");
                double total = rows.getDouble("total_damage");
                List<Damage> damage;
                try (PreparedStatement participants = db.prepareStatement("SELECT player_uuid,player_name,damage FROM dq_dragon_kill_participants WHERE egg_number=? ORDER BY damage DESC,player_uuid")) {
                    participants.setLong(1, eggNumber);
                    try (ResultSet playerRows = participants.executeQuery()) { damage = readDamage(playerRows); }
                }
                try {
                    return Optional.of(new KillRecord(UUID.fromString(rows.getString("dragon_uuid")),
                            UUID.fromString(rows.getString("world_uuid")), rows.getString("world_name"),
                            rows.getInt("level"), rows.getDouble("max_health"), eggNumber,
                            Instant.parse(rows.getString("killed_at")), total, participants(damage, total),
                            new EggLocation(UUID.fromString(rows.getString("egg_world_uuid")), rows.getDouble("egg_x"),
                                    rows.getDouble("egg_y"), rows.getDouble("egg_z"))));
                } catch (RuntimeException ex) { throw new SQLException("Nieprawidłowa historia zabicia smoka", ex); }
            }
        }
    }

    private static List<Damage> readDamage(ResultSet rows) throws SQLException {
        List<Damage> result = new ArrayList<>();
        while (rows.next()) {
            double damage = rows.getDouble("damage");
            if (!Double.isFinite(damage) || damage <= 0) throw new SQLException("Nieprawidłowe obrażenia uczestnika walki");
            try { result.add(new Damage(UUID.fromString(rows.getString("player_uuid")), rows.getString("player_name"), damage)); }
            catch (RuntimeException ex) { throw new SQLException("Nieprawidłowy UUID uczestnika walki", ex); }
        }
        return result;
    }

    private static List<Participant> participants(List<Damage> damage, double total) throws SQLException {
        if (!Double.isFinite(total) || total < 0 || (!damage.isEmpty() && total <= 0))
            throw new SQLException("Nieprawidłowa suma przypisanych obrażeń");
        List<Participant> result = new ArrayList<>();
        for (Damage entry : damage)
            result.add(new Participant(entry.playerId(), entry.name(), entry.amount(), entry.amount() / total * 100.0));
        return List.copyOf(result);
    }

    private static void requireName(String name) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Nazwa nie może być pusta");
    }

    private <T> T transaction(Work<T> work) throws SQLException {
        if (!db.getAutoCommit()) throw new SQLException("Operacja smoka wymaga własnej transakcji");
        db.setAutoCommit(false);
        boolean ended = false;
        try {
            T result = work.run();
            db.commit();
            ended = true;
            return result;
        } catch (SQLException | RuntimeException ex) {
            try { db.rollback(); ended = true; }
            catch (SQLException rollbackFailure) {
                ex.addSuppressed(rollbackFailure);
                logger.severe("Nie udało się cofnąć operacji smoka. Połączenie pozostaje zablokowane: " + rollbackFailure.getMessage());
            }
            throw ex;
        } finally {
            if (ended) {
                try { db.setAutoCommit(true); }
                catch (SQLException ex) { logger.severe("Nie udało się przywrócić połączenia po operacji smoka: " + ex.getMessage()); }
            }
        }
    }
}
