package pl.dailyquests;

import java.util.Collection;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ClockTimeSkipEvent;
import org.bukkit.event.world.TimeSkipEvent;

/** Counts the actual completed night skip while Paper still considers participating players asleep. */
final class SleepQuestListener implements Listener {
    private final Supplier<? extends Collection<? extends Player>> players;
    private final BiConsumer<Player, String> award;

    SleepQuestListener(Supplier<? extends Collection<? extends Player>> players, BiConsumer<Player, String> award) {
        this.players = Objects.requireNonNull(players);
        this.award = Objects.requireNonNull(award);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onClock(ClockTimeSkipEvent event) {
        // Paper 26.3 build 242 has separate HandlerLists. Avoid double credit if a later API shares them.
        if (!(event instanceof TimeSkipEvent)) count(event, null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorld(TimeSkipEvent event) {
        count(event, event.getWorld());
    }

    private void count(ClockTimeSkipEvent event, World localWorld) {
        if (event.isCancelled() || event.getSkipAmount() <= 0
                || event.getSkipReason() != ClockTimeSkipEvent.SkipReason.NIGHT_SKIP) return;
        for (Player player : players.get()) {
            if (!player.isDeeplySleeping() || player.getGameMode() != GameMode.SURVIVAL) continue;
            World world = player.getWorld();
            if (localWorld != null && !localWorld.equals(world)) continue;
            String night = world.getUID() + ":" + Math.floorDiv(world.getFullTime(), 24000L);
            award.accept(player, night);
        }
    }
}
