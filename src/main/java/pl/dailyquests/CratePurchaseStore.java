package pl.dailyquests;

import java.sql.*;
import java.util.UUID;
import java.util.logging.Logger;

/** A paid roll survives disconnects and restarts with its original reward. */
final class CratePurchaseStore {
    record Purchase(int cost, String reward) { }
    private final Connection db;
    private final Logger logger;

    CratePurchaseStore(Connection db, Logger logger) throws SQLException {
        this.db = db;
        this.logger = logger;
        try (Statement statement = db.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS dq_crate_pending (uuid TEXT PRIMARY KEY, cost INTEGER NOT NULL, reward TEXT NOT NULL)");
        }
    }

    Purchase find(UUID player) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT cost,reward FROM dq_crate_pending WHERE uuid=?")) {
            query.setString(1, player.toString());
            try (ResultSet rows = query.executeQuery()) {
                return rows.next() ? new Purchase(rows.getInt(1), rows.getString(2)) : null;
            }
        }
    }

    boolean reserve(UUID player, int cost, String reward) throws SQLException {
        if (cost <= 0 || reward == null || reward.isBlank()) throw new IllegalArgumentException("Nieprawidłowy zakup skrzyni");
        begin();
        boolean ended = false;
        try {
            try (PreparedStatement debit = db.prepareStatement(
                    "UPDATE dq_wallet SET stars=stars-? WHERE uuid=? AND stars>=? AND NOT EXISTS(SELECT 1 FROM dq_crate_pending WHERE uuid=?)")) {
                debit.setInt(1, cost); debit.setString(2, player.toString()); debit.setInt(3, cost);
                debit.setString(4, player.toString());
                if (debit.executeUpdate() != 1) { db.rollback(); ended = true; return false; }
            }
            try (PreparedStatement pending = db.prepareStatement("INSERT INTO dq_crate_pending(uuid,cost,reward) VALUES(?,?,?)")) {
                pending.setString(1, player.toString()); pending.setInt(2, cost); pending.setString(3, reward);
                pending.executeUpdate();
            }
            db.commit();
            ended = true;
            return true;
        } catch (SQLException | RuntimeException ex) {
            ended = rollback(ex);
            throw ex;
        } finally { if (ended) end(); }
    }

    boolean complete(UUID player, String expectedReward, boolean legendary, Runnable giveItems, Runnable restoreItems)
            throws SQLException {
        begin();
        boolean inventoryChanged = false;
        boolean ended = false;
        try {
            try (PreparedStatement claim = db.prepareStatement("DELETE FROM dq_crate_pending WHERE uuid=? AND reward=?")) {
                claim.setString(1, player.toString()); claim.setString(2, expectedReward);
                if (claim.executeUpdate() != 1) { db.rollback(); ended = true; return false; }
            }
            try (PreparedStatement stats = db.prepareStatement(
                    "INSERT INTO dq_crate_stats(uuid,opened,legendary) VALUES(?,1,?) ON CONFLICT(uuid) DO UPDATE SET opened=opened+1,legendary=legendary+excluded.legendary")) {
                stats.setString(1, player.toString()); stats.setInt(2, legendary ? 1 : 0); stats.executeUpdate();
            }
            inventoryChanged = true;
            giveItems.run();
            db.commit();
            ended = true;
            return true;
        } catch (SQLException | RuntimeException ex) {
            ended = rollback(ex);
            if (inventoryChanged) {
                try { restoreItems.run(); } catch (RuntimeException restoreFailure) { ex.addSuppressed(restoreFailure); }
            }
            throw ex;
        } finally { if (ended) end(); }
    }

    private void begin() throws SQLException {
        if (!db.getAutoCommit()) throw new SQLException("Skrzynia wymaga własnej transakcji");
        db.setAutoCommit(false);
    }

    private boolean rollback(Exception cause) {
        try { db.rollback(); return true; }
        catch (SQLException ex) {
            cause.addSuppressed(ex);
            logger.severe("Nie udało się cofnąć transakcji skrzyni. Połączenie pozostaje zablokowane: " + ex.getMessage());
            return false;
        }
    }

    private void end() {
        try { db.setAutoCommit(true); }
        catch (SQLException ex) { logger.severe("Nie udało się przywrócić połączenia po transakcji skrzyni: " + ex.getMessage()); }
    }
}
