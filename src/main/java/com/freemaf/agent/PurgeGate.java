package com.freemaf.agent;
/**
 * S8 Feature 2: the single pure full-stop predicate for the Clear Accounts control.
 * The frame builds a Snapshot from its pipeline and start-in-flight flags on the EDT; this
 * class only decides. No Swing component, no I/O, no side effects, so the rule is unit-testable.
 */
public final class PurgeGate {

    public record Snapshot(StatusMarker.State state, boolean startInFlight, boolean pipelineRunning) {}

    private PurgeGate() {}

    public static boolean fullStop(Snapshot s) {
        if (s == null) return false;
        if (s.state() != StatusMarker.State.STOPPED) return false;
        return !s.startInFlight() && !s.pipelineRunning();
    }
}
