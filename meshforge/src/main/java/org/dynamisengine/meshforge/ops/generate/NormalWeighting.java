package org.dynamisengine.meshforge.ops.generate;

/** Contribution of each incident triangle to a generated vertex normal. */
public enum NormalWeighting {
    AREA, ANGLE, AREA_ANGLE;

    /** Scale the unnormalized cross product at a corner. Its length is twice the face area. */
    double cornerScale(double twiceArea, double edgeDot) {
        double angle = StrictMath.atan2(twiceArea, edgeDot);
        return this == ANGLE ? angle / twiceArea : angle;
    }
}
