package com.fanok.audiobooks.service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ShakeDetectorTest {

    private static final double G = 9.80665;
    private static final int GAME_HZ = 50;

    /**
     * Three seconds of a phone swung {@code hz} times a second, {@code amplitude} m to either side on an arc of
     * {@code radius} m about the wrist or elbow, the arm down, as a sensor of a ±{@code range} g range reads it.
     */
    private static boolean shaken(double hz, double amplitude, double radius, double range, int rate) {
        ShakeDetector detector = new ShakeDetector((float) (range * G));
        double w = 2 * Math.PI * hz;
        boolean shake = false;
        for (int i = 0; i < 3 * rate; i++) {
            double t = (i + 0.13) / rate;
            double speed = amplitude * w * Math.cos(w * t);
            double angle = amplitude / radius * Math.sin(w * t);
            double along = -amplitude * w * w * Math.sin(w * t) + G * Math.sin(angle);
            double toPivot = speed * speed / radius + G * Math.cos(angle);
            shake |= detector.onReading(clip(along, range), clip(toPivot, range), 0, 10_000 + 1_000L * i / rate);
        }
        return shake;
    }

    private static float clip(double value, double range) {
        return (float) Math.max(-range * G, Math.min(range * G, value));
    }

    @Test
    public void anOrdinaryShakeIsHeard() {
        assertTrue(shaken(4, 0.06, 0.30, 8, GAME_HZ));
        assertTrue(shaken(4, 0.06, 0.30, 4, 15));
    }

    /** The harder the swing, the stronger its centripetal force: it never falls under the threshold between jolts. */
    @Test
    public void aFuriousShakeIsHeardToo() {
        assertTrue(shaken(5, 0.08, 0.30, 4, GAME_HZ));
        assertTrue(shaken(5, 0.12, 0.30, 8, GAME_HZ));
        assertTrue(shaken(6, 0.10, 0.15, 8, 15));
    }

    /** Straight from side to side a ±2 g sensor reads 2.24 g at most, with gravity across. */
    @Test
    public void aSensorOfANarrowRangeHearsAShakeAlongOneAxis() {
        assertTrue(shaken(5, 0.10, 1_000, 2, GAME_HZ));
        ShakeDetector detector = new ShakeDetector((float) (2 * G));
        float most = (float) (2 * G);
        assertFalse(detector.onReading(most, 0, 0, 1_000));
        assertFalse(detector.onReading(-most, 0, 0, 1_250));
        assertTrue(detector.onReading(most, 0, 0, 1_500));
    }

    @Test
    public void pickingThePhoneUpIsNoShake() {
        ShakeDetector detector = new ShakeDetector((float) (8 * G));
        boolean shake = false;
        for (int at = 0; at < 3_000; at += 20) {
            boolean jolt = at >= 500 && at < 580 || at >= 900 && at < 960;
            shake |= detector.onReading(0, 0, (float) ((jolt ? 3 : 1) * G), at);
        }
        assertFalse(shake);
    }

    @Test
    public void aStillPhoneAndStepsAreNoShakeWhateverRangeTheSensorTells() {
        for (float range : new float[] {0, 2, (float) (2 * G), (float) (4 * G)}) {
            ShakeDetector detector = new ShakeDetector(range);
            boolean shake = false;
            for (int at = 0; at < 10_000; at += 20) {
                shake |= detector.onReading(0, (float) ((at % 500 < 80 ? 1.7 : 1) * G), 0, at);
            }
            assertFalse("range " + range, shake);
        }
    }

    @Test
    public void joltsOfOneShakeDoNotCountForTheNext() {
        ShakeDetector detector = new ShakeDetector((float) (8 * G));
        float jolt = (float) (3 * G);
        assertFalse(detector.onReading(jolt, 0, 0, 0));
        assertFalse(detector.onReading(jolt, 0, 0, 200));
        assertTrue(detector.onReading(jolt, 0, 0, 400));
        assertFalse(detector.onReading(jolt, 0, 0, 600));
        assertFalse(detector.onReading(jolt, 0, 0, 800));
        assertTrue(detector.onReading(jolt, 0, 0, 1_000));
    }
}
