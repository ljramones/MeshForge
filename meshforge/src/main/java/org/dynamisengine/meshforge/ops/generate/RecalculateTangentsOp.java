package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import java.util.Arrays;

/**
 * Public class RecalculateTangentsOp.
 */
public final class RecalculateTangentsOp implements MeshOp {
    private static final ThreadLocal<float[]> TAN_SCRATCH = ThreadLocal.withInitial(() -> new float[0]);
    private static final ThreadLocal<MeshContext> RUNTIME_CONTEXT = ThreadLocal.withInitial(MeshContext::new);
    private static final AttributeKey POSITION_0 = new AttributeKey(AttributeSemantic.POSITION, 0);
    private static final AttributeKey NORMAL_0 = new AttributeKey(AttributeSemantic.NORMAL, 0);
    private static final AttributeKey UV_0 = new AttributeKey(AttributeSemantic.UV, 0);
    private static final AttributeKey TANGENT_0 = new AttributeKey(AttributeSemantic.TANGENT, 0);

    /**
     * Reusable workspace for bounded-scratch tangent recomputation paths.
     */
    public static final class Workspace {
        private float[] tanScratch = new float[0];

        private float[] ensureScratch(int minLength) {
            if (tanScratch.length >= minLength) {
                return tanScratch;
            }
            tanScratch = new float[minLength];
            return tanScratch;
        }
    }

    @Override
    /**
     * Executes apply.
     * @param mesh parameter value
     * @param context parameter value
     * @return resulting value
     */
    public MeshData apply(MeshData mesh, MeshContext context) {
        return applyWithWorkspace(mesh, context, null);
    }

    /**
     * Runtime-oriented tangent recomputation with caller-managed reusable workspace.
     *
     * @param mesh source mesh
     * @param context mesh context
     * @param workspace reusable workspace or {@code null} for thread-local fallback
     * @return processed mesh
     */
    public MeshData applyWithWorkspace(MeshData mesh, MeshContext context, Workspace workspace) {
        if (mesh.has(TANGENT_0) && mesh.attribute(TANGENT_0).format() != VertexFormat.F32x4) {
            throw new IllegalStateException("TANGENT[0] must be F32x4");
        }
        mesh = splitMirroredCorners(mesh);
        VertexAttributeView position = require(mesh, POSITION_0);
        VertexAttributeView normal = require(mesh, NORMAL_0);
        VertexAttributeView uv = require(mesh, UV_0);

        float[] pos = requireFloat(position, "POSITION");
        float[] nrm = requireFloat(normal, "NORMAL");
        float[] uvData = uv.rawFloatArrayOrNull();
        if (uvData == null) {
            uvData = new float[Math.multiplyExact(uv.vertexCount(), uv.format().components())];
            for (int i = 0; i < uv.vertexCount(); i++) {
                for (int c = 0; c < uv.format().components(); c++) {
                    uvData[i * uv.format().components() + c] = uv.getFloat(i, c);
                }
            }
        }

        int posComps = position.format().components();
        int nrmComps = normal.format().components();
        int uvComps = uv.format().components();

        if (posComps < 3 || nrmComps < 3 || uvComps < 2) {
            throw new IllegalStateException("POSITION/NORMAL/UV components are insufficient");
        }

        VertexAttributeView tangent;
        if (mesh.has(TANGENT_0)) {
            tangent = mesh.attribute(TANGENT_0);
        } else {
            tangent = mesh.addAttribute(AttributeSemantic.TANGENT, 0, VertexFormat.F32x4);
        }
        float[] tanOut = requireFloat(tangent, "TANGENT");

        int vcount = mesh.vertexCount();
        int tangentScalarCount = Math.multiplyExact(vcount, 3);
        int requiredScratch = Math.multiplyExact(tangentScalarCount, 2);
        float[] scratch = workspace == null ? ensureScratch(requiredScratch) : workspace.ensureScratch(requiredScratch);
        Arrays.fill(scratch, 0, requiredScratch, 0.0f);
        float[] tan1 = scratch;
        float[] tan2 = scratch;
        int tan2Base = tangentScalarCount;

        int[] indices = mesh.indicesOrNull();
        if (indices == null) {
            int triCount = vcount / 3;
            for (int t = 0; t < triCount; t++) {
                accumulate(t * 3, t * 3 + 1, t * 3 + 2, pos, posComps, uvData, uvComps, tan1, tan2, tan2Base);
            }
        } else {
            int triCount = indices.length / 3;
            for (int t = 0; t < triCount; t++) {
                int i0 = indices[t * 3];
                int i1 = indices[t * 3 + 1];
                int i2 = indices[t * 3 + 2];
                accumulate(i0, i1, i2, pos, posComps, uvData, uvComps, tan1, tan2, tan2Base);
            }
        }

        for (int i = 0; i < vcount; i++) {
            int no = i * nrmComps;
            int to = i * 3;
            int out = i * 4;

            float nx = nrm[no];
            float ny = nrm[no + 1];
            float nz = nrm[no + 2];

            float tx = tan1[to];
            float ty = tan1[to + 1];
            float tz = tan1[to + 2];

            float normSq = nx * nx + ny * ny + nz * nz;
            float ndott = normSq > 0 ? (nx * tx + ny * ty + nz * tz) / normSq : 0;
            tx -= nx * ndott;
            ty -= ny * ndott;
            tz -= nz * ndott;

            float tLenSq = (tx * tx) + (ty * ty) + (tz * tz);
            if (tLenSq > 1.0e-20f) {
                float invLen = (float) (1.0 / Math.sqrt(tLenSq));
                tx *= invLen;
                ty *= invLen;
                tz *= invLen;
            } else {
                // Cross with the least parallel coordinate axis.
                if (normSq == 0) {
                    tx = 1; ty = 0; tz = 0;
                } else {
                    if (Math.abs(nx) <= Math.min(Math.abs(ny), Math.abs(nz))) {
                        tx = 0; ty = nz; tz = -ny;
                    } else if (Math.abs(ny) <= Math.abs(nz)) {
                        tx = -nz; ty = 0; tz = nx;
                    } else {
                        tx = ny; ty = -nx; tz = 0;
                    }
                    float inv = (float)(1 / Math.sqrt(tx * tx + ty * ty + tz * tz));
                    tx *= inv; ty *= inv; tz *= inv;
                }
            }

            float cx = (ny * tz) - (nz * ty);
            float cy = (nz * tx) - (nx * tz);
            float cz = (nx * ty) - (ny * tx);

            int tan2Offset = tan2Base + to;
            float tan2x = tan2[tan2Offset];
            float tan2y = tan2[tan2Offset + 1];
            float tan2z = tan2[tan2Offset + 2];
            float handedness = ((cx * tan2x) + (cy * tan2y) + (cz * tan2z)) < 0.0f ? -1.0f : 1.0f;

            tanOut[out] = tx;
            tanOut[out + 1] = ty;
            tanOut[out + 2] = tz;
            tanOut[out + 3] = handedness;
        }

        return mesh;
    }

    /**
     * Executes runtime tangent recomputation using a thread-confined context.
     *
     * @param mesh source mesh
     * @param workspace reusable workspace
     * @return processed mesh
     */
    public MeshData applyRuntime(MeshData mesh, Workspace workspace) {
        if (workspace == null) {
            throw new NullPointerException("workspace");
        }
        return applyWithWorkspace(mesh, RUNTIME_CONTEXT.get(), workspace);
    }

    private static MeshData splitMirroredCorners(MeshData mesh) {
        int[] indices = mesh.indicesOrNull();
        if (indices == null) return mesh;
        var uv = require(mesh, UV_0);
        var position = require(mesh, POSITION_0);
        var normal = require(mesh, NORMAL_0);
        int[] groups = new int[indices.length];
        for (int i = 0; i + 2 < indices.length; i += 3) {
            int a = indices[i], b = indices[i + 1], c = indices[i + 2];
            float u = uv.getFloat(a, 0), v = uv.getFloat(a, 1);
            float det = (uv.getFloat(b, 0) - u) * (uv.getFloat(c, 1) - v)
                - (uv.getFloat(c, 0) - u) * (uv.getFloat(b, 1) - v);
            if (Math.abs(det) < 1e-20f) continue;
            double abx = position.getFloat(b, 0) - (double) position.getFloat(a, 0);
            double aby = position.getFloat(b, 1) - (double) position.getFloat(a, 1);
            double abz = position.getFloat(b, 2) - (double) position.getFloat(a, 2);
            double acx = position.getFloat(c, 0) - (double) position.getFloat(a, 0);
            double acy = position.getFloat(c, 1) - (double) position.getFloat(a, 1);
            double acz = position.getFloat(c, 2) - (double) position.getFloat(a, 2);
            double x = aby * acz - abz * acy;
            double y = abz * acx - abx * acz;
            double z = abx * acy - aby * acx;
            // sign(dot(N, T x B)) includes UV orientation and winding relative to the authored normal.
            for (int k = i; k < i + 3; k++) {
                int vertex = indices[k];
                double facing = x * normal.getFloat(vertex, 0) + y * normal.getFloat(vertex, 1)
                    + z * normal.getFloat(vertex, 2);
                if (facing != 0) groups[k] = (facing < 0) == (det < 0) ? 1 : 2;
            }
        }
        return CornerGroups.split(mesh, groups);
    }

    private static void accumulate(
        int i0,
        int i1,
        int i2,
        float[] pos,
        int posComps,
        float[] uv,
        int uvComps,
        float[] tan1,
        float[] tan2,
        int tan2Base
    ) {
        int p0 = i0 * posComps;
        int p1 = i1 * posComps;
        int p2 = i2 * posComps;

        float x1 = pos[p1] - pos[p0];
        float y1 = pos[p1 + 1] - pos[p0 + 1];
        float z1 = pos[p1 + 2] - pos[p0 + 2];

        float x2 = pos[p2] - pos[p0];
        float y2 = pos[p2 + 1] - pos[p0 + 1];
        float z2 = pos[p2 + 2] - pos[p0 + 2];

        int w0 = i0 * uvComps;
        int w1 = i1 * uvComps;
        int w2 = i2 * uvComps;

        float s1 = uv[w1] - uv[w0];
        float t1 = uv[w1 + 1] - uv[w0 + 1];
        float s2 = uv[w2] - uv[w0];
        float t2 = uv[w2 + 1] - uv[w0 + 1];

        float denom = s1 * t2 - s2 * t1;
        if (Math.abs(denom) < 1.0e-20f) {
            return;
        }
        float r = 1.0f / denom;

        float sx = (t2 * x1 - t1 * x2) * r;
        float sy = (t2 * y1 - t1 * y2) * r;
        float sz = (t2 * z1 - t1 * z2) * r;

        float tx = (s1 * x2 - s2 * x1) * r;
        float ty = (s1 * y2 - s2 * y1) * r;
        float tz = (s1 * z2 - s2 * z1) * r;

        add3(tan1, 0, i0, sx, sy, sz);
        add3(tan1, 0, i1, sx, sy, sz);
        add3(tan1, 0, i2, sx, sy, sz);

        add3(tan2, tan2Base, i0, tx, ty, tz);
        add3(tan2, tan2Base, i1, tx, ty, tz);
        add3(tan2, tan2Base, i2, tx, ty, tz);
    }

    private static void add3(float[] arr, int base, int index, float x, float y, float z) {
        int o = base + (index * 3);
        arr[o] += x;
        arr[o + 1] += y;
        arr[o + 2] += z;
    }

    private static float[] ensureScratch(int minLength) {
        float[] scratch = TAN_SCRATCH.get();
        if (scratch.length >= minLength) {
            return scratch;
        }
        float[] grown = new float[minLength];
        TAN_SCRATCH.set(grown);
        return grown;
    }

    private static VertexAttributeView require(MeshData mesh, AttributeKey key) {
        VertexAttributeView view = mesh.attributeOrNull(key);
        if (view == null) {
            throw new IllegalStateException("Missing required attribute: " + key.semantic() + "[" + key.setIndex() + "]");
        }
        return view;
    }

    private static float[] requireFloat(VertexAttributeView view, String label) {
        float[] values = view.rawFloatArrayOrNull();
        if (values == null) {
            throw new IllegalStateException(label + " must be float-backed");
        }
        return values;
    }
}
