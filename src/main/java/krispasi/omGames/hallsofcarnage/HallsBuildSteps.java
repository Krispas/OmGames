package krispasi.omGames.hallsofcarnage;

import java.util.ArrayList;
import java.util.List;

/**
 * The building of a floor, cut into short steps, so that it can be spread over many ticks.
 */
final class HallsBuildSteps {
    private final List<Step> steps = new ArrayList<>();
    private int next;

    void add(String phase, Runnable action) {
        steps.add(new Step(phase, action));
    }

    void runAll() {
        runFor(Long.MAX_VALUE);
    }

    /** Runs at least one step, and more until the time is used up. */
    void runFor(long nanos) {
        long start = System.nanoTime();
        while (!isDone()) {
            steps.get(next++).action().run();
            if (System.nanoTime() - start >= nanos) {
                return;
            }
        }
    }

    boolean isDone() {
        return next >= steps.size();
    }

    /** True when everything but the last step is done. */
    boolean isLast() {
        return next >= steps.size() - 1;
    }

    double progress() {
        return steps.isEmpty() ? 1.0 : (double) next / steps.size();
    }

    String phase() {
        return isDone() ? "Arrival" : steps.get(next).phase();
    }

    private record Step(String phase, Runnable action) {
    }
}
