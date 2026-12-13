package pl.dailyquests;

import java.sql.*;
import java.util.UUID;
import java.util.logging.Logger;

/** Contract, stars and normal inventory/XP failures are settled as one operation. */
final class GerwantRewardStore {
    static boolean claim(Connection db, Logger logger, UUID player, String day, int slot, String expectedId,
                         int required, int stars, Runnable giveReward, Runnable restoreReward) throws SQLException {
        if (!db.getAutoCommit()) throw new SQLException("Kontrakt Gerwanta wymaga własnej transakcji");
        db.setAutoCommit(false);
        boolean rewardChanged = false;
        boolean ended = false;
        try {
            try (PreparedStatement claim = db.prepareStatement(
                    "UPDATE gerwant_contracts SET claimed=1 WHERE uuid=? AND day=? AND slot=? AND contract_id=? AND claimed=0 AND progress>=?")) {
                claim.setString(1, player.toString()); claim.setString(2, day); claim.setInt(3, slot);
                claim.setString(4, expectedId); claim.setInt(5, required);
                if (claim.executeUpdate() != 1) { db.rollback(); ended = true; return false; }
            }
            try (PreparedStatement wallet = db.prepareStatement(
                    "INSERT INTO dq_wallet(uuid,stars) VALUES(?,?) ON CONFLICT(uuid) DO UPDATE SET stars=MIN(2147483647,stars+excluded.stars)")) {
                wallet.setString(1, player.toString()); wallet.setInt(2, Math.max(0, stars)); wallet.executeUpdate();
            }
            rewardChanged = true;
            giveReward.run();
            db.commit();
            ended = true;
            return true;
        } catch (SQLException | RuntimeException ex) {
            try { db.rollback(); ended = true; }
            catch (SQLException rollbackFailure) {
                ex.addSuppressed(rollbackFailure);
                logger.severe("Nie udało się cofnąć kontraktu Gerwanta; połączenie pozostaje zablokowane: " + rollbackFailure.getMessage());
            }
            if (rewardChanged) {
                try { restoreReward.run(); } catch (RuntimeException restoreFailure) { ex.addSuppressed(restoreFailure); }
            }
            throw ex;
        } finally {
            try { if (ended) db.setAutoCommit(true); }
            catch (SQLException ex) { logger.severe("Nie udało się przywrócić połączenia po kontrakcie Gerwanta: " + ex.getMessage()); }
        }
    }
}
