package com.lindepuu.mibridge.sleep;

/** Standalone JDK regression test; no Android runtime or external dependencies. */
public final class SleepStateFilterTest {
    private static void expect(int expected, int actual) {
        if (expected != actual) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) {
        SleepStateFilter filter = new SleepStateFilter();
        expect(0, filter.accept(5, true)); // stale first report
        expect(0, filter.getState());
        int[] raw = {3, 3, 5, 3, 3, 4, 4};
        int[] transitions = {0, 0, 5, 0, 0, 4, 0};
        int[] states = {0, 0, 5, 5, 5, 4, 4};
        for (int i = 0; i < raw.length; i++) {
            expect(transitions[i], filter.accept(raw[i], false));
            expect(states[i], filter.getState());
        }
        expect(0, filter.accept(-1, false));
        expect(0, filter.accept(6, false));
        expect(4, filter.getState());
        expect(5, filter.accept(5, false)); // next sleep
        expect(0, filter.accept(5, false)); // duplicate does not rearm
        filter.reset();
        expect(0, filter.accept(5, true)); // reconnect
        expect(0, filter.getState());
        expect(4, filter.accept(4, false));
        filter.reset();
        expect(0, filter.accept(4, true));
        expect(5, filter.accept(5, false));
        // The same first cached 5 and subsequent ambiguous 3 are compatible
        // with both a real sleeper and an already-awake watch. A first-report
        // activation cannot distinguish these two cases. Fail open.
        for (String scenario : new String[] {"still asleep on reconnect", "awake with stale cache"}) {
            filter.reset();
            expect(0, filter.accept(5, true));
            expect(0, filter.accept(3, false));
            expect(0, filter.getState());
            System.out.println("Indistinguishable reconnect case: " + scenario);
        }
        // A report before subscribe acknowledgement also lacks acceptance.
        filter.reset();
        expect(0, filter.accept(3, true));
        expect(0, filter.accept(5, true));
        expect(0, filter.accept(3, false));
        expect(0, filter.getState());
        expect(5, filter.accept(5, false));
        expect(0, filter.accept(5, false));
        expect(4, filter.accept(4, false));
        System.out.println("SleepStateFilter: all checks passed");
    }
}
