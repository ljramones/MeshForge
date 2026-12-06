package org.dynamisengine.meshforge.ops.simplify;

import java.util.Objects;

/** Per-material triangle ratio, error budget and attribute weights for Ops.simplify. */
public record SimplifyOptions(double ratio, Constraints constraints, float normalWeight,
                              float uvWeight, float colorWeight) {
    /** Relative error uses the longest side of the active range's bounding box. */
    public record Constraints(float maxError, boolean absoluteError, boolean lockBorder, boolean prune) {
        public Constraints {
            if (!(maxError >= 0)) throw new IllegalArgumentException("Invalid maximum error");
        }
    }

    public SimplifyOptions {
        if (!(ratio >= 0 && ratio <= 1)) throw new IllegalArgumentException("Ratio outside [0, 1]");
        Objects.requireNonNull(constraints, "constraints");
        requireWeight(normalWeight);
        requireWeight(uvWeight);
        requireWeight(colorWeight);
    }

    /** Weigh each component of NORMAL, UV0 and COLOR0 by one. Zero disables a stream. */
    public SimplifyOptions(double ratio) {
        this(ratio, new Constraints(Float.MAX_VALUE, false, false, false), 1, 1, 1);
    }

    static void requireWeight(float value) {
        if (!Float.isFinite(value) || value < 0) throw new IllegalArgumentException("Invalid attribute weight");
    }
}
