package pl.dailyquests;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.logging.Logger;

/** Durable currency and reward claims must succeed or roll back together. */
final class QuestRewardStore {
    private final Connection db;
    private final Logger logger;
    private interface Claim { boolean apply() throws SQLException; }

    QuestRewardStore(Connection db, Logger logger) { this.db = db; this.logger = logger; }

    boolean claimTask(UUID player, String day, String taskId, int required, int stars) {
        return claimTask(player, day, taskId, required, stars, () -> {}, () -> {});
    }

    boolean claimTask(UUID player, String day, String taskId, int required, int stars,
                      Runnable deliver, Runnable restore) {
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
        }, deliver, restore);
    }

    boolean claimWeekly(UUID player, String week, String challengeId, int required, int stars) {
        return claimWeekly(player, week, challengeId, required, stars, () -> {}, () -> {});
    }

    boolean claimWeekly(UUID player, String week, String challengeId, int required, int stars,
                        Runnable deliver, Runnable restore) {
        return claim(player, stars, () -> {
            try (PreparedStatement statement = db.prepareStatement(
                    "UPDATE weekly_tasks SET claimed=1 WHERE uuid=? AND week=? AND claimed=0 AND EXISTS (SELECT 1 FROM weekly_challenge_progress p WHERE p.uuid=weekly_tasks.uuid AND p.week=weekly_tasks.week AND p.challenge_id=? AND p.progress>=?)")) {
                statement.setString(1, player.toString()); statement.setString(2, week);
                statement.setString(3, challengeId); statement.setInt(4, required);
                return statement.executeUpdate() == 1;
            }
        }, deliver, restore);
    }

    boolean claimSet(UUID player, String day, String dimension) {
        return claimSetWithStreak(player, day, dimension).claimed();
    }

    record SetClaim(boolean claimed, int streak) { }

    SetClaim claimSetWithStreak(UUID player, String day, String dimension) {
        return claimSetWithStreak(player, day, dimension, ignored -> {}, () -> {});
    }

    SetClaim claimSetWithStreak(UUID player, String day, String dimension, IntConsumer deliver, Runnable restore) {
        int[] updatedStreak = {0};
        boolean claimed = claim(player, 5, () -> {
            try (PreparedStatement statement = db.prepareStatement(
                    "INSERT OR IGNORE INTO daily_set_rewards(uuid,day,dimension) VALUES(?,?,?)")) {
                statement.setString(1, player.toString()); statement.setString(2, day); statement.setString(3, dimension);
                if (statement.executeUpdate() != 1) return false;
            }
            if (dimension.equals("OVERWORLD")) {
                String yesterday = LocalDate.parse(day).minusDays(1).toString();
                try (PreparedStatement update = db.prepareStatement(
                        "INSERT INTO player_stats(uuid,streak,last_streak_day) VALUES(?,1,?) ON CONFLICT(uuid) DO UPDATE SET streak=CASE WHEN last_streak_day=? THEN MIN(2147483647,streak+1) ELSE 1 END,last_streak_day=excluded.last_streak_day WHERE last_streak_day<>excluded.last_streak_day")) {
                    update.setString(1, player.toString()); update.setString(2, day); update.setString(3, yesterday);
                    if (update.executeUpdate() == 1) {
                        try (PreparedStatement query = db.prepareStatement("SELECT streak FROM player_stats WHERE uuid=?")) {
                            query.setString(1, player.toString());
                            try (var result = query.executeQuery()) { if (result.next()) updatedStreak[0] = result.getInt(1); }
                        }
                    }
                }
            }
            return true;
        }, () -> deliver.accept(updatedStreak[0]), restore);
        return new SetClaim(claimed, claimed ? updatedStreak[0] : 0);
    }

    private boolean claim(UUID player, int stars, Claim operation, Runnable deliver, Runnable restore) {
        boolean transaction = false;
        boolean transactionFinished = false;
        boolean deliveryStarted = false;
        try {
            if (!db.getAutoCommit()) throw new SQLException("Niezakończona transakcja przed odbiorem nagrody");
            db.setAutoCommit(false);
            transaction = true;
            if (!operation.apply()) { db.rollback(); transactionFinished = true; return false; }
            try (PreparedStatement wallet = db.prepareStatement(
                    "INSERT INTO dq_wallet(uuid,stars) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET stars=MIN(2147483647,stars+excluded.stars)")) {
                wallet.setString(1, player.toString()); wallet.setInt(2, Math.max(0, stars)); wallet.executeUpdate();
            }
            deliveryStarted = true;
            deliver.run();
            db.commit();
            transactionFinished = true;
            return true;
        } catch (SQLException | RuntimeException ex) {
            if (transaction) try { db.rollback(); transactionFinished = true; } catch (SQLException rollback) { ex.addSuppressed(rollback); }
            if (deliveryStarted) try { restore.run(); } catch (RuntimeException rollback) { ex.addSuppressed(rollback); }
            logger.warning("Nie udało się zapisać odbioru nagrody: " + ex.getMessage());
            for (Throwable failure : ex.getSuppressed()) logger.severe("Nie odtworzono stanu nagrody: " + failure.getMessage());
            return false;
        } finally {
            if (transactionFinished) try { db.setAutoCommit(true); } catch (SQLException ex) { logger.severe(ex.getMessage()); }
        }
    }
}
