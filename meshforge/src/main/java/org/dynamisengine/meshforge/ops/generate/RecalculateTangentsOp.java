package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import org.dynamisengine.meshforge.ops.parallel.MeshRegions;

/** Builds a tangent frame per vertex, splitting shared vertices at changes of handedness. */
public final class RecalculateTangentsOp implements MeshOp {
    // UV samples are floats. Allow eight binary32 ulps at one for input rounding when the two products nearly cancel.
    // Scale the tolerance by each UV axis separately so changing texture units preserves the test.
    private static final double UV_RELATIVE_EPSILON = 0x1p-20;
    private static final ThreadLocal<Workspace> LOCAL = ThreadLocal.withInitial(Workspace::new);
    private static final AttributeKey POSITION = new AttributeKey(AttributeSemantic.POSITION, 0);
    private static final AttributeKey NORMAL = new AttributeKey(AttributeSemantic.NORMAL, 0);
    private static final AttributeKey UV = new AttributeKey(AttributeSemantic.UV, 0);
    private static final AttributeKey TANGENT = new AttributeKey(AttributeSemantic.TANGENT, 0);

    /** Thread-confined scratch for repeated tangent generation. */
    public static final class Workspace {
        // A valid face can have a derivative larger than Float.MAX_VALUE when its U span is tiny.
        private double[] sums = new double[0];
        private byte[] signs = new byte[0];
        private double[] faceDirections = new double[0];
        private byte[] cornerSigns = new byte[0];
        private int[] duplicates;
        private int[] originals;
        private int[] remapped;
        private int vertexCount;
        private int splitCount;

        private void begin(int count) {
            vertexCount = count;
            splitCount = 0;
            remapped = null;
            int length = Math.multiplyExact(count, 3);
            if (sums.length < length) sums = new double[length];
            else Arrays.fill(sums, 0, length, 0.0);
            if (signs.length < count) signs = new byte[count];
            else Arrays.fill(signs, 0, count, (byte) 0);
        }

        private int vertexFor(int vertex, byte sign, int[] indices, int corner) {
            if (sign == 0 || signs[vertex] == sign) return vertex;
            if (signs[vertex] == 0) {
                signs[vertex] = sign;
                return vertex;
            }
            return split(vertex, indices, corner);
        }

        private int split(int vertex, int[] indices, int corner) {
            if (remapped == null) {
                remapped = indices.clone();
                if (duplicates == null || duplicates.length < vertexCount) duplicates = new int[vertexCount];
                else Arrays.fill(duplicates, 0, vertexCount, 0);
                if (originals == null) originals = new int[16];
            }
            int duplicate = duplicates[vertex];
            if (duplicate == 0) {
                duplicate = Math.addExact(vertexCount, splitCount);
                if (splitCount == originals.length) originals = Arrays.copyOf(originals, Math.multiplyExact(splitCount, 2));
                originals[splitCount++] = vertex;
                duplicates[vertex] = duplicate;
                int length = Math.multiplyExact(duplicate + 1, 3);
                if (length > sums.length) sums = Arrays.copyOf(sums, Math.max(length, sums.length + sums.length / 2));
                Arrays.fill(sums, length - 3, length, 0.0);
            }
            remapped[corner] = duplicate;
            return duplicate;
        }
    }

    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        return applyWithWorkspace(mesh, context, null);
    }

    /** Generates tangents using caller-owned scratch, or thread-local scratch when workspace is null. */
    public MeshData applyWithWorkspace(MeshData mesh, MeshContext context, Workspace workspace) {
        return generate(mesh, workspace == null ? LOCAL.get() : workspace, context.executor());
    }

    /** Generates tangents with caller-owned, thread-confined scratch. */
    public MeshData applyRuntime(MeshData mesh, Workspace workspace) {
        return generate(mesh, java.util.Objects.requireNonNull(workspace, "workspace"), ForkJoinPool.commonPool());
    }

    private static MeshData generate(MeshData mesh, Workspace work, Executor executor) {
        if (mesh.has(TANGENT) && mesh.attribute(TANGENT).format() != VertexFormat.F32x4) {
            throw new IllegalStateException("TANGENT[0] must be F32x4");
        }
        var position = require(mesh, POSITION);
        var normal = require(mesh, NORMAL);
        var texcoord = require(mesh, UV);
        float[] pos = position.rawFloatArrayOrNull(), normals = normal.rawFloatArrayOrNull();
        int positionWidth = position.format().components(), normalWidth = normal.format().components(), uvWidth = texcoord.format().components();
        if (pos == null || normals == null || positionWidth < 3 || normalWidth < 3 || uvWidth < 2) {
            throw new IllegalStateException("Tangents require float-backed POSITION and NORMAL xyz and at least two UV components");
        }
        float[] uv = texcoord.rawFloatArrayOrNull();
        if (uv == null) {
            uv = new float[Math.multiplyExact(mesh.vertexCount(), uvWidth)];
            for (int i = 0; i < mesh.vertexCount(); i++) {
                uv[i * uvWidth] = texcoord.getFloat(i, 0);
                uv[i * uvWidth + 1] = texcoord.getFloat(i, 1);
            }
        }

        boolean uniformNormal = hasUniformNormal(normals, normalWidth);
        work.begin(mesh.vertexCount());
        int[] indices = mesh.indicesOrNull();
        int corners = indices == null ? mesh.vertexCount() : indices.length;
        var regions = MeshRegions.faces(mesh);
        // Uniform normals require only one handedness classification per face.
        // Stream that inexpensive case directly into the ordered accumulator.
        boolean stage = !uniformNormal && regions.count() > 1;
        if (stage && work.faceDirections.length < corners) {
            work.faceDirections = new double[corners];
            work.cornerSigns = new byte[corners];
        }
        float[] coordinates = uv;
        if (!stage) {
            directions(work, indices, pos, positionWidth, normals, normalWidth, coordinates, uvWidth,
                uniformNormal, 0, corners - corners % 3, false);
        } else {
            MeshRegions.run(executor, regions.count(), r -> directions(work, indices, pos, positionWidth,
                normals, normalWidth, coordinates, uvWidth, false, regions.start(r) * 3,
                regions.end(r) * 3, true));
            // Handedness splits and floating-point sums are numbered in original corner order.
            for (int corner = 0; corner + 2 < corners; corner += 3) {
                if (work.cornerSigns[corner] == 2) continue;
                int a = indices == null ? corner : indices[corner];
                int b = indices == null ? corner + 1 : indices[corner + 1];
                int c = indices == null ? corner + 2 : indices[corner + 2];
                sumFace(work, indices, corner, a, b, c, work.cornerSigns[corner], work.cornerSigns[corner + 1],
                    work.cornerSigns[corner + 2], work.faceDirections[corner], work.faceDirections[corner + 1],
                    work.faceDirections[corner + 2]);
            }
        }

        if (work.splitCount > 0) {
            mesh = CornerGroups.duplicateVertices(mesh, work.remapped, Arrays.copyOf(work.originals, work.splitCount));
            work.remapped = null;
        }
        var tangent = mesh.has(TANGENT) ? mesh.attribute(TANGENT) : mesh.addAttribute(AttributeSemantic.TANGENT, 0, VertexFormat.F32x4);
        float[] out = tangent.rawFloatArrayOrNull();
        int vertexCount = mesh.vertexCount();
        int blocks = MeshRegions.vertexBlocks(vertexCount);
        MeshRegions.run(executor, blocks, r -> {
            int start = r * MeshRegions.BLOCK;
            int end = blocks == 1 ? vertexCount : start + Math.min(MeshRegions.BLOCK, vertexCount - start);
            for (int v = start; v < end; v++) {
                int original = v < work.vertexCount ? v : work.originals[v - work.vertexCount];
                int sign = work.signs[original];
                int n = original * normalWidth, t = v * 3;
                TangentFrame.write(out, v * 4, normals[n], normals[n + 1], normals[n + 2],
                    work.sums[t], work.sums[t + 1], work.sums[t + 2]);
                out[v * 4 + 3] = (v < work.vertexCount ? sign : -sign) < 0 ? -1f : 1f;
            }
        });
        return mesh;
    }

    private static void directions(Workspace work, int[] indices, float[] pos, int positionWidth,
                                   float[] normals, int normalWidth, float[] uv, int uvWidth,
                                   boolean uniformNormal, int start, int end, boolean stage) {
        for (int corner = start; corner < end; corner += 3) {
            int a = indices == null ? corner : indices[corner];
            int b = indices == null ? corner + 1 : indices[corner + 1];
            int c = indices == null ? corner + 2 : indices[corner + 2];
            int uvA = a * uvWidth, uvB = b * uvWidth, uvC = c * uvWidth;
            double s1 = (double) uv[uvB] - uv[uvA], s2 = (double) uv[uvC] - uv[uvA];
            double t1 = (double) uv[uvB + 1] - uv[uvA + 1], t2 = (double) uv[uvC + 1] - uv[uvA + 1];
            double det = s1 * t2 - s2 * t1;
            double uvScale = Math.max(Math.abs(s1), Math.abs(s2)) * Math.max(Math.abs(t1), Math.abs(t2));
            if (Math.abs(det) <= UV_RELATIVE_EPSILON * uvScale) {
                if (stage) work.cornerSigns[corner] = 2;
                continue;
            }

            int posA = a * positionWidth, posB = b * positionWidth, posC = c * positionWidth;
            double x1 = (double) pos[posB] - pos[posA], x2 = (double) pos[posC] - pos[posA];
            double y1 = (double) pos[posB + 1] - pos[posA + 1], y2 = (double) pos[posC + 1] - pos[posA + 1];
            double z1 = (double) pos[posB + 2] - pos[posA + 2], z2 = (double) pos[posC + 2] - pos[posA + 2];
            double inverse = 1.0 / det;
            double tx = (t2 * x1 - t1 * x2) * inverse;
            double ty = (t2 * y1 - t1 * y2) * inverse;
            double tz = (t2 * z1 - t1 * z2) * inverse;

            // The geometric normal and UV determinant classify each corner even with reversed winding.
            double fx = y1 * z2 - z1 * y2, fy = z1 * x2 - x1 * z2, fz = x1 * y2 - y1 * x2;
            byte signA = handedness(normals, a * normalWidth, fx, fy, fz, det);
            byte signB = uniformNormal ? signA : handedness(normals, b * normalWidth, fx, fy, fz, det);
            byte signC = uniformNormal ? signA : handedness(normals, c * normalWidth, fx, fy, fz, det);
            if (stage) {
                work.faceDirections[corner] = tx;
                work.faceDirections[corner + 1] = ty;
                work.faceDirections[corner + 2] = tz;
                work.cornerSigns[corner] = signA;
                work.cornerSigns[corner + 1] = signB;
                work.cornerSigns[corner + 2] = signC;
            } else {
                sumFace(work, indices, corner, a, b, c, signA, signB, signC, tx, ty, tz);
            }
        }
    }

    private static void sumFace(Workspace work, int[] indices, int corner, int a, int b, int c,
                                byte signA, byte signB, byte signC, double tx, double ty, double tz) {
        a = work.vertexFor(a, signA, indices, corner);
        b = work.vertexFor(b, signB, indices, corner + 1);
        c = work.vertexFor(c, signC, indices, corner + 2);
        accumulate(work.sums, a, tx, ty, tz);
        accumulate(work.sums, b, tx, ty, tz);
        accumulate(work.sums, c, tx, ty, tz);
    }

    private static boolean hasUniformNormal(float[] normals, int width) {
        for (int n = width; n < normals.length; n += width) {
            if (normals[n] != normals[0] || normals[n + 1] != normals[1] || normals[n + 2] != normals[2]) return false;
        }
        return true;
    }

    private static byte handedness(float[] normal, int n, double x, double y, double z, double det) {
        double facing = x * normal[n] + y * normal[n + 1] + z * normal[n + 2];
        if (facing == 0) return 0;
        // With top-left UVs, cross(N, T) * w points toward decreasing V.
        return (byte) ((facing < 0) == (det < 0) ? -1 : 1);
    }

    private static void accumulate(double[] sums, int vertex, double x, double y, double z) {
        int offset = vertex * 3;
        sums[offset] += x;
        sums[offset + 1] += y;
        sums[offset + 2] += z;
    }

    private static VertexAttributeView require(MeshData mesh, AttributeKey key) {
        var view = mesh.attributeOrNull(key);
        if (view == null) throw new IllegalStateException("Missing required attribute: " + key);
        return view;
    }
}
