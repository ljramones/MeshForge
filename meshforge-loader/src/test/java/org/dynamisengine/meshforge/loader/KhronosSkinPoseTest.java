package org.dynamisengine.meshforge.loader;

import java.nio.file.Path;
import java.util.*;
import java.util.zip.CRC32C;
import org.dynamisengine.gltf.*;
import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.bounds.*;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.vectrix.core.Matrix4f;
import org.dynamisengine.vectrix.core.Quaternionf;
import org.dynamisengine.vectrix.core.Vector3f;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

/** Mesh-local linear blend skinning oracle for the single-primitive Khronos skin fixtures. */
public class KhronosSkinPoseTest {
    @ParameterizedTest
    @ValueSource(strings = {"SimpleSkin/SimpleSkin.gltf", "RiggedSimple/RiggedSimple.glb"})
    void packedSkinTracksUnlimitedAuthoredSkin(String file) throws Exception {
        check(Path.of("../fixtures/khronos", file));
    }

    public static void main(String[] paths) throws Exception {
        for (String path : paths) check(Path.of(path));
    }

    public static List<Aabbf> check(Path file) throws Exception {
        var doc = GltfReader.read(file);
        int meshNode = 0;
        while (doc.nodes().get(meshNode).skin() == null) meshNode++;
        var node = doc.nodes().get(meshNode);
        var skin = doc.skins().get(node.skin());
        var mesh = new GltfMeshLoader().loadMeshes(file, MeshLoadOptions.defaults()).get(node.mesh());
        var prepared = MeshPipeline.run(mesh, Ops.skinWeightsU8());
        var packed = MeshPacker.pack(prepared, Packers.realtime());
        var bytes = packed.vertexBuffer();
        var layout = packed.layout();
        var ws = layout.entry(new AttributeKey(WEIGHTS, 0));
        var js = layout.entry(new AttributeKey(JOINTS, 0));
        assertEquals(VertexFormat.UNORM8x4, ws.format());
        var primitives = doc.meshes().get(node.mesh()).primitives();
        assertEquals(1, primitives.size());
        var attrs = primitives.getFirst().attributes();
        var positions = doc.accessors().get(attrs.get("POSITION"));
        assertEquals(positions.count(), mesh.vertexCount());
        List<GltfAccessor> weights = new ArrayList<>(), joints = new ArrayList<>();
        attrs.keySet().stream().filter(k -> k.startsWith("WEIGHTS_")).sorted().forEach(k -> {
            weights.add(doc.accessors().get(attrs.get(k)));
            joints.add(doc.accessors().get(attrs.get(k.replace("WEIGHTS_", "JOINTS_"))));
        });
        var bind = new Extents();
        int[] ids = new int[4*positions.count()], codes = new int[ids.length];
        for (int v = 0; v < positions.count(); v++) {
            bind.add(positions.getFloat(v,0), positions.getFloat(v,1), positions.getFloat(v,2));
            int offset = v*layout.strideBytes(), sum = 0;
            for (int k = 0; k < 4; k++) {
                int code = Byte.toUnsignedInt(bytes.get(offset + ws.offsetBytes() + k));
                codes[4*v+k] = code;
                ids[4*v+k] = switch (js.format()) {
                    case U8x4 -> Byte.toUnsignedInt(bytes.get(offset + js.offsetBytes()+k));
                    case U16x4 -> Short.toUnsignedInt(bytes.getShort(offset + js.offsetBytes()+2*k));
                    default -> throw new AssertionError(js.format());
                };
                assertEquals(code / 255f, prepared.attribute(WEIGHTS, 0).getFloat(v,k));
                assertEquals(prepared.attribute(JOINTS, 0).getInt(v,k), ids[4*v+k]);
                sum += code;
            }
            assertEquals(255, sum);
        }
        double maxError = 0;
        List<Aabbf> envelopes = new ArrayList<>();
        List<Vector3f> posed = new ArrayList<>();
        for (var animation : doc.animations()) {
            var keys = new TreeSet<Float>();
            for (var sampler : animation.samplers()) {
                var times = doc.accessors().get(sampler.input());
                for (int i = 0; i < times.count(); i++) keys.add(times.getFloat(i,0));
            }
            var samples = new TreeSet<>(keys);
            for (float t : keys) if (keys.higher(t) != null) samples.add((t + keys.higher(t))*.5f);
            for (float t : samples) {
                Matrix4f[] world = worlds(doc, animation, t);
                var meshInverse = new Matrix4f(world[meshNode]).invert();
                Matrix4f[] transforms = new Matrix4f[skin.joints().size()];
                for (int j = 0; j < transforms.length; j++) {
                    var ibm = new Matrix4f();
                    if (skin.inverseBindMatrices() != null)
                        ibm.set(tuple(doc.accessors().get(skin.inverseBindMatrices()), j));
                    transforms[j] = new Matrix4f(meshInverse).mul(world[skin.joints().get(j)]).mul(ibm);
                }
                var box = new Extents();
                for (int v = 0; v < mesh.vertexCount(); v++) {
                    var p = new Vector3f(positions.getFloat(v,0), positions.getFloat(v,1), positions.getFloat(v,2));
                    var unlimited = new Vector3f();
                    float sum = 0;
                    for (int s = 0; s < weights.size(); s++) for (int k = 0; k < 4; k++) {
                        float w = weights.get(s).getFloat(v,k);
                        if (w == 0) continue;
                        int joint = (int)joints.get(s).getInteger(v,k);
                        unlimited.fma(w, transforms[joint].transformPosition(p, new Vector3f()));
                        sum += w;
                    }
                    unlimited.div(sum);
                    var actual = new Vector3f();
                    for (int k = 0; k < 4; k++) {
                        int lane = 4*v+k;
                        actual.fma(codes[lane]/255f, transforms[ids[lane]].transformPosition(p, new Vector3f()));
                    }
                    maxError = Math.max(maxError, unlimited.distance(actual));
                    box.add(actual.x, actual.y, actual.z);
                    box.add(unlimited.x, unlimited.y, unlimited.z);
                    posed.add(actual); posed.add(unlimited);
                }
                envelopes.add(box.box());
            }
        }
        assertFalse(envelopes.isEmpty());
        var bounds = MeshPipeline.run(mesh, Ops.deformingBounds(List.of(), envelopes)).boundsOrNull();
        var b = bounds.aabb();
        var sphere = bounds.sphere();
        for (var p : posed) {
            assertTrue(p.x >= b.minX() && p.x <= b.maxX() && p.y >= b.minY() && p.y <= b.maxY()
                    && p.z >= b.minZ() && p.z <= b.maxZ());
            double x = (double)p.x - sphere.centerX(), y = (double)p.y - sphere.centerY(), z = (double)p.z - sphere.centerZ();
            assertTrue(x*x+y*y+z*z <= (double)sphere.radius()*sphere.radius());
        }
        double diagonal = bind.min.distance(bind.max);
        var crc = new CRC32C();
        crc.update(bytes);
        System.out.printf(Locale.ROOT, "%s vertices=%d poses=%d maxDisplacement=%.9g diagonal=%.9g error=%.6f%% crc32c=%08x%n",
            file.getFileName(), mesh.vertexCount(), envelopes.size(), maxError, diagonal, 100*maxError/diagonal, crc.getValue());
        assertTrue(maxError <= .005 * diagonal);
        return List.copyOf(envelopes);
    }

    private static Matrix4f[] worlds(GltfDocument doc, GltfDocument.Animation animation, float time) {
        int n = doc.nodes().size();
        Matrix4f[] world = new Matrix4f[n], local = new Matrix4f[n];
        int[] parent = new int[n];
        Arrays.fill(parent, -1);
        for (int i = 0; i < n; i++) {
            var node = doc.nodes().get(i);
            for (int child : node.children()) parent[child] = i;
            if (!node.matrix().isEmpty()) {
                local[i] = new Matrix4f().set(values(node.matrix(), new float[16]));
                continue;
            }
            float[] t = values(node.translation(), new float[3]), s = values(node.scale(), new float[]{1,1,1});
            float[] r = values(node.rotation(), new float[]{0,0,0,1});
            for (var channel : animation.channels()) {
                if (channel.node() != i) continue;
                var sampler = animation.samplers().get(channel.sampler());
                float[] sample = sample(doc, sampler, time, channel.path().equals("rotation"));
                switch (channel.path()) {
                    case "translation" -> t = sample;
                    case "rotation" -> r = sample;
                    case "scale" -> s = sample;
                    default -> throw new AssertionError(channel.path());
                }
            }
            local[i] = new Matrix4f().translationRotateScale(t[0],t[1],t[2], r[0],r[1],r[2],r[3], s[0],s[1],s[2]);
        }
        for (int i = 0; i < n; i++) world(i, parent, local, world);
        return world;
    }

    private static Matrix4f world(int i, int[] parent, Matrix4f[] local, Matrix4f[] world) {
        if (world[i] == null) world[i] = parent[i] < 0 ? local[i] :
            new Matrix4f(world(parent[i], parent, local, world)).mul(local[i]);
        return world[i];
    }

    private static float[] values(List<Float> source, float[] defaults) {
        for (int k = 0; k < source.size(); k++) defaults[k] = source.get(k);
        return defaults;
    }

    private static float[] tuple(GltfAccessor a, int i) {
        float[] out = new float[a.components()];
        for (int k = 0; k < out.length; k++) out[k] = a.getFloat(i,k);
        return out;
    }

    private static float[] sample(GltfDocument doc, GltfDocument.Sampler s, float time, boolean rotation) {
        var times = doc.accessors().get(s.input());
        var output = doc.accessors().get(s.output());
        int i = 0;
        while (i+1 < times.count() && times.getFloat(i+1,0) <= time) i++;
        float[] a = tuple(output,i);
        if (time <= times.getFloat(i,0) || i+1 == times.count() || s.interpolation().equals("STEP")) return a;
        assertEquals("LINEAR", s.interpolation());
        float alpha = (time-times.getFloat(i,0))/(times.getFloat(i+1,0)-times.getFloat(i,0));
        float[] b = tuple(output,i+1);
        if (rotation) {
            var q = new Quaternionf(a[0],a[1],a[2],a[3]).normalize()
                .slerp(new Quaternionf(b[0],b[1],b[2],b[3]).normalize(), alpha);
            return new float[]{q.x,q.y,q.z,q.w};
        }
        for (int k = 0; k < a.length; k++) a[k] += alpha*(b[k]-a[k]);
        return a;
    }

    private static final class Extents {
        final Vector3f min = new Vector3f(Float.POSITIVE_INFINITY), max = new Vector3f(Float.NEGATIVE_INFINITY);
        void add(float x, float y, float z) {
            min.set(Math.min(x,min.x),Math.min(y,min.y),Math.min(z,min.z));
            max.set(Math.max(x,max.x),Math.max(y,max.y),Math.max(z,max.z));
        }
        Aabbf box() { return new Aabbf(min.x,min.y,min.z,max.x,max.y,max.z); }
    }
}
