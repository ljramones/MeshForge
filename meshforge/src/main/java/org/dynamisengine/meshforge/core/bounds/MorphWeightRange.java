package org.dynamisengine.meshforge.core.bounds;

/** Inclusive interval for an independently varying morph weight. */
public record MorphWeightRange(float min, float max) {
    public MorphWeightRange {
        if (!Float.isFinite(min) || !Float.isFinite(max) || min > max)
            throw new IllegalArgumentException("Expected a finite, ordered morph weight range");
    }
}
