package com.fanok.audiobooks.service;

/**
 * Tells a shake of the phone from its accelerometer's readings: three jolts, each at least {@link #GAP_MS} after the
 * one before, within {@link #WITHIN_MS}; picking the phone up or putting it down is one jolt. Every reading past the
 * threshold is a jolt, not only a crossing of it: swung hard about the wrist or elbow, the phone is held on its arc by
 * a force past the threshold all the time, and a shake seen by its crossings went unnoticed the harder it was.
 */
final class ShakeDetector {

    private static final double GRAVITY = 9.80665;
    private static final double JOLT = 2.4 * GRAVITY;
    /** For a sensor of a ±2 g range, which never reads {@link #JOLT} along one axis, however hard the phone is shaken. */
    private static final double NARROW_JOLT = 1.8 * GRAVITY;
    private static final long GAP_MS = 200;
    private static final long WITHIN_MS = 1_500;
    private static final long NEVER = Long.MIN_VALUE / 2;

    private final double jolt;
    private long last = NEVER;
    private long beforeLast = NEVER;

    /** @param maxRange the most the sensor reads along an axis, m/s² */
    ShakeDetector(float maxRange) {
        jolt = maxRange < JOLT ? NARROW_JOLT : JOLT;
    }

    /** A reading in m/s² at {@code now} (ms); true when it completes a shake, whose jolts then count no more. */
    boolean onReading(float x, float y, float z, long now) {
        if (Math.sqrt(x * x + y * y + z * z) <= jolt || now - last < GAP_MS) {
            return false;
        }
        boolean shake = now - beforeLast <= WITHIN_MS;
        beforeLast = shake ? NEVER : last;
        last = shake ? NEVER : now;
        return shake;
    }
}
