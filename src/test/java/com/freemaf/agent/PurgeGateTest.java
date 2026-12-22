package com.freemaf.agent;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
/** S8 step 8.2: pure unit locks for the sole Clear Accounts enablement predicate. */
class PurgeGateTest {
    @Test
    void fullStopIsTrueOnlyForStoppedWithNoStartAndNoPipeline() {
        assertTrue(PurgeGate.fullStop(new PurgeGate.Snapshot(StatusMarker.State.STOPPED, false, false)));
    }
    @Test
    void fullStopIsFalseForEveryNonStoppedStateAndEveryFlagCombination() {
        StatusMarker.State[] notStopped = {StatusMarker.State.WORKING, StatusMarker.State.PLANNING,
                StatusMarker.State.PAUSED, StatusMarker.State.CALIBRATION};
        for (StatusMarker.State state : notStopped) {
            for (int flags = 0; flags < 4; flags++) {
                boolean start = (flags & 1) != 0;
                boolean pipeline = (flags & 2) != 0;
                assertFalse(PurgeGate.fullStop(new PurgeGate.Snapshot(state, start, pipeline)));
            }
        }
    }
    @Test
    void fullStopIsFalseWhileAStartIsInFlight() {
        assertFalse(PurgeGate.fullStop(new PurgeGate.Snapshot(StatusMarker.State.STOPPED, true, false)));
        assertFalse(PurgeGate.fullStop(new PurgeGate.Snapshot(StatusMarker.State.STOPPED, true, true)));
    }
    @Test
    void fullStopIsFalseWhileThePipelineIsRunning() {
        assertFalse(PurgeGate.fullStop(new PurgeGate.Snapshot(StatusMarker.State.STOPPED, false, true)));
    }
    @Test
    void fullStopIsFalseForNullSnapshotAndNullState() {
        assertFalse(PurgeGate.fullStop(null));
        assertFalse(PurgeGate.fullStop(new PurgeGate.Snapshot(null, false, false)));
    }
}
