package pl.dailyquests;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import java.util.logging.Logger;

/** Durable currency and reward claims must succeed or roll back together. */
final class QuestRewardStore {
    private final Connection db;
    private final Logger logger;
    private interface Claim { boolean apply() throws SQLException; }

    QuestRewardStore(Connection db, Logger logger) { this.db = db; this.logger = logger; }

    boolean claimTask(UUID player, String day, String taskId, int required, int stars) {
        return claim(player, stars, () -> {
            try (PreparedStatement statement = db.prepareStatement(
                    "UPDATE player_tasks SET claimed=1 WHERE uuid=? AND day=? AND task_id=? AND progress>=? AND claimed=0")) {
                statement.setString(1, player.toString()); statement.setString(2, day);
                statement.setString(3, taskId); statement.setInt(4, required);
                if (statement.executeUpdate() != 1) return false;
            }
            try (PreparedStatement stats = db.prepareStatement(
                    "INSERT INTO player_stats(uuid,total_completed) VALUES(?,1) ON CONFLICT(uuid) DO UPDATE SET total_completed=total_completed+1")) {
                stats.setString(1, player.toString()); stats.executeUpdate();
            }
            return true;
        });
    }

    boolean claimWeekly(UUID player, String week, String challengeId, int required, int stars) {
        return claim(player, stars, () -> {
            try (PreparedStatement statement = db.prepareStatement(
                    "UPDATE weekly_tasks SET claimed=1 WHERE uuid=? AND week=? AND challenge_id=? AND progress>=? AND claimed=0")) {
                statement.setString(1, player.toString()); statement.setString(2, week);
                statement.setString(3, challengeId); statement.setInt(4, required);
                return statement.executeUpdate() == 1;
            }
        });
    }

    boolean claimSet(UUID player, String day, String dimension) {
        return claim(player, 5, () -> {
            try (PreparedStatement statement = db.prepareStatement(
                    "INSERT OR IGNORE INTO daily_set_rewards(uuid,day,dimension) VALUES(?,?,?)")) {
                statement.setString(1, player.toString()); statement.setString(2, day); statement.setString(3, dimension);
                return statement.executeUpdate() == 1;
            }
        });
    }

    private boolean claim(UUID player, int stars, Claim operation) {
        boolean transaction = false;
        try {
            if (!db.getAutoCommit()) throw new SQLException("Niezakończona transakcja przed odbiorem nagrody");
            db.setAutoCommit(false);
            transaction = true;
            if (!operation.apply()) { db.rollback(); return false; }
            try (PreparedStatement wallet = db.prepareStatement(
                    "INSERT INTO dq_wallet(uuid,stars) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET stars=MIN(2147483647,stars+excluded.stars)")) {
                wallet.setString(1, player.toString()); wallet.setInt(2, Math.max(0, stars)); wallet.executeUpdate();
            }
            db.commit();
            return true;
        } catch (SQLException ex) {
            if (transaction) try { db.rollback(); } catch (SQLException rollback) { ex.addSuppressed(rollback); }
            logger.warning("Nie udało się zapisać odbioru nagrody: " + ex.getMessage());
            return false;
        } finally {
            if (transaction) try { db.setAutoCommit(true); } catch (SQLException ex) { logger.severe(ex.getMessage()); }
        }
    }
}
