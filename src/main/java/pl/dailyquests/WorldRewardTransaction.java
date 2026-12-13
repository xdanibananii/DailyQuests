package pl.dailyquests;

import java.sql.Connection;
import java.sql.SQLException;

/** Couples a database reservation with reversible, synchronous Bukkit delivery. */
final class WorldRewardTransaction {
    @FunctionalInterface
    interface Reservation {
        boolean reserve() throws SQLException;
    }

    private WorldRewardTransaction() { }

    static boolean complete(Connection db, Reservation reservation, Runnable deliver, Runnable restore)
            throws SQLException {
        if (!db.getAutoCommit()) throw new SQLException("Inna transakcja jest już aktywna");
        db.setAutoCommit(false);
        boolean deliveryStarted = false;
        boolean committed = false;
        boolean transactionFinished = false;
        Throwable failure = null;
        try {
            if (!reservation.reserve()) {
                db.rollback();
                transactionFinished = true;
                return false;
            }
            deliveryStarted = true;
            deliver.run();
            db.commit();
            committed = true;
            transactionFinished = true;
            return true;
        } catch (SQLException | RuntimeException ex) {
            failure = ex;
            try { db.rollback(); transactionFinished = true; }
            catch (SQLException rollbackFailure) { ex.addSuppressed(rollbackFailure); }
            if (deliveryStarted) {
                try { restore.run(); } catch (RuntimeException restoreFailure) { ex.addSuppressed(restoreFailure); }
            }
            throw ex;
        } finally {
            try {
                // JDBC may commit pending work when auto-commit is enabled. Never do that
                // after a failed rollback: leave this connection blocked for further owners.
                if (transactionFinished) db.setAutoCommit(true);
            }
            catch (SQLException restoreModeFailure) {
                if (failure != null) failure.addSuppressed(restoreModeFailure);
                else if (committed) java.util.logging.Logger.getLogger(WorldRewardTransaction.class.getName())
                        .log(java.util.logging.Level.SEVERE,
                                "Nagroda została zatwierdzona, ale nie odtworzono trybu połączenia SQLite", restoreModeFailure);
                else throw restoreModeFailure;
            }
        }
    }
}
