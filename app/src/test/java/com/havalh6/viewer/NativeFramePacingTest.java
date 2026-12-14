package com.havalh6.viewer;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativeFramePacingTest {
    private static final long TICK = 16_666_666;
    private final NativeFramePacing pacing = new NativeFramePacing(TICK);

    private void late(int tick) {
        pacing.sample(tick * TICK, TICK + 1, TICK/2 + 1, 0);
    }

    @Test public void replayedSamplesCannotStartAStreakOrSpendCooldown() {
        late(1);
        late(1);
        for (int i = 2; i <= 5; i++) late(i);
        assertFalse(pacing.take(6 * TICK));
        late(6);
        assertTrue(pacing.take(7 * TICK));
        for (int i = 0; i < 65; i++) late(4);
        for (int i = 7; i <= 71; i++) {
            late(i);
            assertEquals(i == 71, pacing.take(i * TICK));
        }
    }

    @Test public void oneRecoveryAfterFiveLateSwapsThenAtLeast65SamplesBeforeAnother() {
        for (int i = 1; i <= 70; i++) {
            late(i);
            assertEquals(i == 5 || i == 70, pacing.take((i + 2) * TICK));
            assertFalse(pacing.take((i + 2) * TICK));
        }
    }

    @Test public void slowLayoutOrAnOnTimeFrameCannotTriggerRecovery() {
        for (int i = 1; i <= 100; i++) {
            if (i % 2 == 0) pacing.sample(i * TICK, TICK + 1, TICK/2, 0);
            else pacing.sample(i * TICK, TICK, TICK/2 + 1, 0);
            assertFalse(pacing.take((i + 2) * TICK));
        }
    }

    @Test public void missingSamplesAndIdleGapsBreakTheStreak() {
        for (int i = 1; i <= 4; i++) late(i);
        pacing.sample(5 * TICK, 2 * TICK, TICK, 1);
        for (int i = 6; i <= 8; i++) late(i);
        assertFalse(pacing.take(10 * TICK));
        for (int i = 20; i <= 23; i++) late(i);
        assertFalse(pacing.take(25 * TICK));
        late(24);
        assertTrue(pacing.take(26 * TICK));
    }

    @Test public void anExpiredSampleOrRecoveredWindowNeverDelaysLaterWork() {
        for (int i = 1; i <= 5; i++) late(i);
        assertFalse(pacing.take(10 * TICK));
        for (int i = 6; i <= 70; i++) late(i);
        pacing.sample(71 * TICK, TICK/2, TICK/10, 0);
        assertFalse(pacing.take(72 * TICK));
    }
}
