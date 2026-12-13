package pl.dailyquests;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.logging.Logger;

/** Commits a shared-storage row together with a reversible inventory change. */
final class SharedStorageStore {
    @FunctionalInterface
    private interface Change {
        boolean apply() throws SQLException;
    }

    private final Connection db;
    private final Logger logger;

    SharedStorageStore(Connection db, Logger logger) {
        this.db = db;
        this.logger = logger;
    }

    boolean deposit(String itemData, Runnable removeItems, Runnable restoreItems) throws SQLException {
        return transfer(() -> {
            try (PreparedStatement insert = db.prepareStatement(
                    "INSERT INTO filip_shared_items(item_data,deposited_at) VALUES(?,?)")) {
                insert.setString(1, itemData);
                insert.setLong(2, System.currentTimeMillis());
                return insert.executeUpdate() == 1;
            }
        }, removeItems, restoreItems);
    }

    boolean withdraw(long id, String expectedData, String remainingData, Runnable giveItems, Runnable restoreItems)
            throws SQLException {
        return transfer(() -> {
            String sql = remainingData == null
                    ? "DELETE FROM filip_shared_items WHERE id=? AND item_data=?"
                    : "UPDATE filip_shared_items SET item_data=? WHERE id=? AND item_data=?";
            try (PreparedStatement update = db.prepareStatement(sql)) {
                int index = 1;
                if (remainingData != null) update.setString(index++, remainingData);
                update.setLong(index++, id);
                update.setString(index, expectedData);
                return update.executeUpdate() == 1;
            }
        }, giveItems, restoreItems);
    }

    private boolean transfer(Change change, Runnable changeInventory, Runnable restoreInventory) throws SQLException {
        if (!db.getAutoCommit()) throw new SQLException("Magazyn Filipa wymaga własnej transakcji");
        db.setAutoCommit(false);
        boolean inventoryChanged = false;
        boolean transactionFinished = false;
        Throwable failure = null;
        try {
            if (!change.apply()) {
                db.rollback();
                transactionFinished = true;
                return false;
            }
            inventoryChanged = true;
            changeInventory.run();
            db.commit();
            transactionFinished = true;
            return true;
        } catch (SQLException | RuntimeException ex) {
            failure = ex;
            try { db.rollback(); transactionFinished = true; }
            catch (SQLException rollbackFailure) {
                ex.addSuppressed(rollbackFailure);
                logger.severe("Nie cofnięto transakcji magazynu Filipa; połączenie pozostaje zablokowane: "
                        + rollbackFailure.getMessage());
            }
            if (inventoryChanged) {
                try { restoreInventory.run(); } catch (RuntimeException restoreFailure) { ex.addSuppressed(restoreFailure); }
            }
            throw ex;
        } finally {
            try { if (transactionFinished) db.setAutoCommit(true); }
            catch (SQLException restoreModeFailure) {
                if (failure != null) failure.addSuppressed(restoreModeFailure);
                // The transfer may already be committed. Do not report it as rolled back or retry it.
                logger.severe("Nie udało się przywrócić połączenia po operacji magazynu Filipa: "
                        + restoreModeFailure.getMessage());
            }
        }
    }
}
