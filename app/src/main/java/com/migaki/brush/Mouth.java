package com.migaki.brush;

/** The mouth as a ring of 28 teeth, seen as in a mirror, and the way through it. */
final class Mouth {
    static final int TEETH = 28;
    static final String[] ZONES = {"Upper left", "Upper front", "Upper right", "Lower right", "Lower front", "Lower left"};
    /** First tooth of every zone. Teeth run clockwise from the upper left molar. */
    static final int[] FIRST = {0, 4, 10, 14, 18, 24, 28};

    private static final int[] SIX = {0, 1, 2, 3, 4, 5};
    /** White goes over the front again, Gum care over the back. All steps are 20 seconds. */
    static int[] path(int mode) {
        if (mode == 1) return new int[] {0, 1, 2, 3, 4, 5, 1, 4};
        if (mode == 2) return new int[] {0, 1, 2, 3, 4, 5, 0, 2, 3, 5};
        return SIX;
    }

    static int step(int mode, float seconds, int length) {
        int n = path(mode).length;
        return Math.max(0, Math.min(n - 1, (int) (seconds * n / Math.max(1, length))));
    }
    static int zone(int mode, float seconds, int length) { return path(mode)[step(mode, seconds, length)]; }

    /** How far through its step, 0 to 1. */
    static float within(int mode, float seconds, int length) {
        float x = seconds * path(mode).length / Math.max(1, length);
        return Math.max(0, Math.min(1, x - step(mode, seconds, length)));
    }

    static int tooth(int mode, float seconds, int length) {
        int z = zone(mode, seconds, length), n = FIRST[z + 1] - FIRST[z];
        return FIRST[z] + Math.min(n - 1, (int) (within(mode, seconds, length) * n));
    }

    /** How often a tooth has been passed, its present pass counted in part. */
    static float passes(int tooth, int mode, float seconds, int length) {
        int[] p = path(mode);
        int now = step(mode, seconds, length);
        float sum = 0;
        for (int i = 0; i <= now && seconds > 0; i++) {
            int z = p[i];
            if (tooth < FIRST[z] || tooth >= FIRST[z + 1]) continue;
            int n = FIRST[z + 1] - FIRST[z];
            sum += i < now ? 1 : Math.max(0, Math.min(1, within(mode, seconds, length) * n - (tooth - FIRST[z])));
        }
        return sum;
    }

    static boolean big(int t) { return t < 4 || t >= 24 || t >= 10 && t < 18; }
}
