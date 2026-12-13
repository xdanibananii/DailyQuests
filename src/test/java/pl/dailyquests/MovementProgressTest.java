package pl.dailyquests;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MovementProgressTest {
    private final MovementProgress progress = new MovementProgress();
    private final UUID player = UUID.fromString("1749294a-fcf7-4aa9-8823-4f4b154fa01e");
    private static final String WALK = "2026-12-13:world-a:WALK";

    @Test void accumulatesFractionsAndCarriesOnlyTheUncountedDistance() {
        assertEquals(0, progress.add(player, WALK, 0.25));
        assertEquals(0, progress.add(player, WALK, 0.5));
        assertEquals(1, progress.add(player, WALK, 0.25));
        assertEquals(2, progress.add(player, WALK, 2.75));
        assertEquals(1, progress.add(player, WALK, 0.25));
        assertEquals(0, progress.add(player, WALK, 0));
    }

    @Test void fractionsCannotBeTransferredBetweenMeansOfTravel() {
        assertEquals(0, progress.add(player, WALK, 0.75));
        assertEquals(0, progress.add(player, "2026-12-13:world-a:BOAT", 0.5));
        assertEquals(0, progress.add(player, "2026-12-13:world-a:SWIM", 0.5));
        assertEquals(0, progress.add(player, "2026-12-13:world-a:GLIDE", 0.5));
        assertEquals(0, progress.add(player, "2026-12-13:world-a:RIDE", 0.5));
        assertEquals(0, progress.add(player, WALK, 0.5));
        assertEquals(1, progress.add(player, WALK, 0.5));
    }

    @Test void nextDayStartsWithoutPreviousDaysRemainder() {
        assertEquals(0, progress.add(player, WALK, 0.75));
        String tomorrow = "2026-12-14:world-a:WALK";
        assertEquals(0, progress.add(player, tomorrow, 0.5));
        assertEquals(1, progress.add(player, tomorrow, 0.5));
    }

    @Test void anotherWorldStartsWithoutPreviousWorldsRemainder() {
        assertEquals(0, progress.add(player, WALK, 0.75));
        String anotherWorld = "2026-12-13:world-b:WALK";
        assertEquals(0, progress.add(player, anotherWorld, 0.5));
        assertEquals(1, progress.add(player, anotherWorld, 0.5));
    }

    @Test void teleportResetPreventsCarryingDistanceToTheDestination() {
        assertEquals(0, progress.add(player, WALK, 0.75));
        progress.reset(player);
        assertEquals(0, progress.add(player, WALK, 0.5));
        assertEquals(1, progress.add(player, WALK, 0.5));
        progress.reset(player);
        progress.reset(player); // Quit/game-mode/teleport handlers may reset the same player safely.
        assertEquals(0, progress.add(player, WALK, 0.5));
    }

    @Test void impossibleOrNonFiniteSegmentsAreRejectedAndClearEarlierFractions() {
        for (double invalid : new double[]{-0.1, 32.001, Double.MAX_VALUE,
                Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            progress.reset(player);
            assertEquals(0, progress.add(player, WALK, 0.75));
            assertEquals(0, progress.add(player, WALK, invalid), "segment=" + invalid);
            assertEquals(0, progress.add(player, WALK, 0.5), "remainder survived " + invalid);
            assertEquals(1, progress.add(player, WALK, 0.5));
        }
    }

    @Test void maximumPlausibleSegmentIsAcceptedWithoutLosingFractions() {
        assertEquals(0, progress.add(player, WALK, 0.75));
        assertEquals(32, progress.add(player, WALK, 32));
        assertEquals(1, progress.add(player, WALK, 0.25));
    }

    @Test void playersDoNotShareOrResetEachOthersDistance() {
        UUID other = UUID.fromString("3ba29c70-4c62-4abc-8210-261e2d852a59");
        assertEquals(0, progress.add(player, WALK, 0.75));
        assertEquals(0, progress.add(other, WALK, 0.5));
        progress.reset(player);
        assertEquals(1, progress.add(other, WALK, 0.5));
        assertEquals(0, progress.add(player, WALK, 0.5));
    }
}
