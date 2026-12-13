package pl.dailyquests;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Fractional distance is isolated by day, world and means of travel. */
final class MovementProgress {
    private record Remainder(String scope, double distance) { }
    private final Map<UUID, Remainder> remainders = new HashMap<>();

    int add(UUID player, String scope, double distance) {
        if (!Double.isFinite(distance) || distance < 0 || distance > 32) {
            reset(player);
            return 0;
        }
        Remainder previous = remainders.get(player);
        double total = distance + (previous != null && previous.scope().equals(scope) ? previous.distance() : 0);
        int blocks = (int) Math.floor(total);
        remainders.put(player, new Remainder(scope, total - blocks));
        return blocks;
    }

    void reset(UUID player) { remainders.remove(player); }
}
