package org.dynamisengine.meshforge.api;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;

/** Wall-clock stage timings for the most recent profiled fast preparation, in nanoseconds. */
public final class RuntimeStageProfile {
    private long totalNs, validateNs, removeDegeneratesNs, normalsNs, tangentsNs, boundsNs;
    private boolean trustedFastPathUsed;

    public long totalNs() { return totalNs; }
    public long validateNs() { return validateNs; }
    public long removeDegeneratesNs() { return removeDegeneratesNs; }
    public long normalsNs() { return normalsNs; }
    public long tangentsNs() { return tangentsNs; }
    public long boundsNs() { return boundsNs; }
    public boolean trustedFastPathUsed() { return trustedFastPathUsed; }

    public void reset() {
        totalNs = validateNs = removeDegeneratesNs = normalsNs = tangentsNs = boundsNs = 0;
        trustedFastPathUsed = false;
    }

    MeshData run(MeshData input, RealtimeOptions options) {
        reset();
        long start = System.nanoTime();
        var steps = options.steps(input);
        var context = new MeshContext();
        MeshData current = input.copy();
        trustedFastPathUsed = options.usesTrustedSteps();
        for (var step : steps) {
            if (!step.when().matches(input)) continue;
            long stageStart = System.nanoTime();
            current = step.op().apply(current, context);
            long elapsed = System.nanoTime() - stageStart;
            if (step == Pipelines.VALIDATE) validateNs = elapsed;
            else if (step == Pipelines.DEGENERATES) removeDegeneratesNs = elapsed;
            else if (step == Pipelines.SMOOTH_NORMALS) normalsNs = elapsed;
            else if (step == Pipelines.REPAIR || step == Pipelines.TANGENTS || step == Pipelines.REPAIR_GENERATED) tangentsNs += elapsed;
            else if (step == Pipelines.BOUNDS) boundsNs = elapsed;
        }
        totalNs = System.nanoTime() - start;
        return current;
    }
}
