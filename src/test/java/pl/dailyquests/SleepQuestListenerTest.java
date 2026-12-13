package pl.dailyquests;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.world.ClockTimeSkipEvent;
import org.bukkit.event.world.TimeSkipEvent;
import org.junit.jupiter.api.Test;

class SleepQuestListenerTest {
    private final World first = world("88f0f15e-4eb9-4910-9d59-a38861d728dd", 37000);
    private final World second = world("db294109-5b58-407a-b317-5e730d0b532a", 85000);
    private final Player sleeper = player(first, true, GameMode.SURVIVAL);
    private final Player anotherSleeper = player(second, true, GameMode.SURVIVAL);
    private final List<Player> online = new ArrayList<>(List.of(sleeper, anotherSleeper));
    private record Credit(Player player, String night) { }
    private final List<Credit> credits = new ArrayList<>();
    private final SleepQuestListener listener = new SleepQuestListener(() -> online, (player, night) -> credits.add(new Credit(player, night)));

    @Test void perWorldSkipCountsOnlySleepersInThatWorld() {
        listener.onWorld(new TimeSkipEvent(first, ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, 11000));
        assertEquals(List.of(new Credit(sleeper, first.getUID() + ":1")), credits);
    }

    @Test void globalClockSkipCountsEligibleSleepersAcrossWorlds() {
        listener.onClock(new ClockTimeSkipEvent(ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, 11000));
        assertEquals(List.of(new Credit(sleeper, first.getUID() + ":1"),
                new Credit(anotherSleeper, second.getUID() + ":3")), credits);
    }

    @Test void subclassDispatchedToBothHandlersStillCountsTheLocalSkipOnce() {
        TimeSkipEvent event = new TimeSkipEvent(first, ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, 11000);
        listener.onClock(event);
        listener.onWorld(event);
        assertEquals(1, credits.size());
        assertSame(sleeper, credits.getFirst().player());
    }

    @Test void cancellationTimeCommandsAndNonPositiveSkipsNeverCountAsSleep() {
        ClockTimeSkipEvent cancelled = new ClockTimeSkipEvent(ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, 11000);
        cancelled.setCancelled(true);
        listener.onClock(cancelled);
        TimeSkipEvent cancelledLocal = new TimeSkipEvent(first, ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, 11000);
        cancelledLocal.setCancelled(true);
        listener.onWorld(cancelledLocal);
        for (ClockTimeSkipEvent.SkipReason reason : List.of(ClockTimeSkipEvent.SkipReason.COMMAND, ClockTimeSkipEvent.SkipReason.CUSTOM)) {
            listener.onClock(new ClockTimeSkipEvent(reason, 11000));
            listener.onWorld(new TimeSkipEvent(first, reason, 11000));
        }
        for (long amount : new long[]{0, -1}) {
            listener.onClock(new ClockTimeSkipEvent(ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, amount));
            listener.onWorld(new TimeSkipEvent(first, ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, amount));
        }
        assertTrue(credits.isEmpty());
    }

    @Test void simplyLyingInBedAndNonSurvivalPlayersDoNotCount() {
        online.clear();
        online.add(player(first, false, GameMode.SURVIVAL));
        online.add(player(first, true, GameMode.CREATIVE));
        online.add(player(first, true, GameMode.ADVENTURE));
        online.add(player(first, true, GameMode.SPECTATOR));
        listener.onClock(new ClockTimeSkipEvent(ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, 11000));
        listener.onWorld(new TimeSkipEvent(first, ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, 11000));
        assertTrue(credits.isEmpty());
    }

    @Test void nightIdentityChangesAtTheMinecraftDayBoundaryAndKeepsWorldIdentity() {
        when(first.getFullTime()).thenReturn(23999L);
        listener.onWorld(new TimeSkipEvent(first, ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, 1));
        when(first.getFullTime()).thenReturn(24000L);
        listener.onWorld(new TimeSkipEvent(first, ClockTimeSkipEvent.SkipReason.NIGHT_SKIP, 24000));
        assertEquals(first.getUID() + ":0", credits.get(0).night());
        assertEquals(first.getUID() + ":1", credits.get(1).night());
    }

    @Test void bothPaperEventTypesHaveSeparateMonitorHandlersIgnoringCancelledEvents() throws Exception {
        for (Method method : List.of(SleepQuestListener.class.getMethod("onClock", ClockTimeSkipEvent.class),
                SleepQuestListener.class.getMethod("onWorld", TimeSkipEvent.class))) {
            EventHandler handler = method.getAnnotation(EventHandler.class);
            assertNotNull(handler);
            assertEquals(EventPriority.MONITOR, handler.priority());
            assertTrue(handler.ignoreCancelled());
        }
        assertNotSame(ClockTimeSkipEvent.getHandlerList(), TimeSkipEvent.getHandlerList(),
                "Paper 26.3 build 242 dispatches local and global time skips on different HandlerLists");
    }

    private static World world(String uuid, long time) {
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.fromString(uuid));
        when(world.getFullTime()).thenReturn(time);
        return world;
    }

    private static Player player(World world, boolean deeplySleeping, GameMode mode) {
        Player player = mock(Player.class);
        when(player.getWorld()).thenReturn(world);
        when(player.isDeeplySleeping()).thenReturn(deeplySleeping);
        when(player.getGameMode()).thenReturn(mode);
        return player;
    }
}
