import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Locale;
import java.util.TreeMap;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.ops.cluster.ClusterPartition;
import static java.lang.foreign.ValueLayout.*;

/** Compare just partitionClusters on the exact draw-local inputs from P10. */
public class PartitionCompare {
    static final int TARGET = 16;
    static final ValueLayout.OfInt LE_INT = JAVA_INT.withOrder(ByteOrder.LITTLE_ENDIAN);
    static final ValueLayout.OfFloat LE_FLOAT = JAVA_FLOAT.withOrder(ByteOrder.LITTLE_ENDIAN);
    static volatile int checksum;

    record Draw(float[] xyz, int[] counts, int[] corners, MemorySegment positions, MemorySegment lengths,
                MemorySegment indices, MemorySegment output) {
        ClusterPartition.Result javaPartition() {
            return ClusterPartition.partition(corners, counts, xyz, xyz.length / 3, 3, TARGET);
        }
        int nativePartition(MethodHandle nativeFn) throws Throwable {
            return (int) (long) nativeFn.invokeExact(output, indices, (long) corners.length, lengths,
                (long) counts.length, positions, (long) (xyz.length / 3), 12L, (long) TARGET);
        }
    }

    static Draw[] read(Path path, Arena arena) throws Exception {
        try (var channel = FileChannel.open(path, StandardOpenOption.READ)) {
            var data = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size(), arena);
            if (data.get(LE_INT, 0) != 0x50313101 || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN)
                throw new IllegalArgumentException("Expected a little-endian P11 partition fixture");
            Draw[] draws = new Draw[data.get(LE_INT, 4)];
            long offset = 8;
            for (int i = 0; i < draws.length; i++) {
                int vertices = data.get(LE_INT, offset), clusters = data.get(LE_INT, offset + 4);
                int corners = data.get(LE_INT, offset + 8);
                offset += 12;
                var xyz = data.asSlice(offset, vertices * 12L);
                offset += xyz.byteSize();
                var counts = data.asSlice(offset, clusters * 4L);
                offset += counts.byteSize();
                var indices = data.asSlice(offset, corners * 4L);
                offset += indices.byteSize();
                draws[i] = new Draw(xyz.toArray(LE_FLOAT), counts.toArray(LE_INT), indices.toArray(LE_INT),
                    xyz, counts, indices, arena.allocate(JAVA_INT, clusters));
            }
            if (offset != data.byteSize()) throw new IllegalArgumentException("Unexpected fixture bytes");
            return draws;
        }
    }

    static void histogram(int[] groups, int count, TreeMap<Integer,Integer> hist) {
        int[] sizes = new int[count];
        for (int id : groups) sizes[id]++;
        for (int size : sizes) {
            if (size < 1 || size > TARGET + TARGET / 3) throw new AssertionError("Invalid group size " + size);
            hist.merge(size, 1, Integer::sum);
        }
    }

    static double median(TreeMap<Integer,Integer> histogram, int groups) {
        int i = 0, a = 0, b = 0;
        for (var entry : histogram.entrySet()) {
            int end = i + entry.getValue();
            if (i <= (groups - 1) / 2 && (groups - 1) / 2 < end) a = entry.getKey();
            if (i <= groups / 2 && groups / 2 < end) b = entry.getKey();
            i = end;
        }
        return (a + b) / 2.0;
    }

    interface Job { int run() throws Throwable; }

    static long batch(Job job, int repeat) throws Throwable {
        int sum = 0;
        long begin = System.nanoTime();
        for (int i = 0; i < repeat; i++) sum += job.run();
        long elapsed = System.nanoTime() - begin;
        checksum = sum;
        return elapsed;
    }

    static double[] times(Draw[] draws, MethodHandle fn) throws Throwable {
        Job java = () -> {
            int groups = 0;
            for (var d : draws) {
                var result = d.javaPartition();
                groups += result.groupCount() + result.groups()[0];
            }
            return groups;
        };
        Job nativeOp = () -> {
            int groups = 0;
            for (var d : draws) groups += d.nativePartition(fn) + d.output.get(JAVA_INT, 0);
            return groups;
        };
        // Batch short inputs so clock resolution and tiered compilation do not set the ratio.
        int repeat = 1;
        long warmupStart = System.nanoTime();
        for (int i = 0; i < 3 || System.nanoTime() - warmupStart < 700_000_000L; i++) {
            long javaNs = batch(java, repeat);
            long nativeNs = batch(nativeOp, repeat);
            if (Math.min(javaNs, nativeNs) < 2_000_000 && repeat < 1024) repeat *= 2;
        }
        double[] j = new double[7], n = new double[7];
        for (int i = 0; i < j.length; i++) {
            if (i % 2 == 0) n[i] = batch(nativeOp, repeat);
            j[i] = batch(java, repeat);
            if (i % 2 != 0) n[i] = batch(nativeOp, repeat);
        }
        Arrays.sort(j);
        Arrays.sort(n);
        return new double[]{j[3] / (repeat * 1e6), n[3] / (repeat * 1e6)};
    }

    public static void main(String[] args) throws Throwable {
        boolean timing = switch (args[0]) {
            case "time" -> true;
            case "check" -> false;
            default -> throw new IllegalArgumentException("Expected check or time");
        };
        var reference = Files.readAllLines(Path.of(args[2]));
        try (var library = Arena.ofConfined()) {
            var symbol = SymbolLookup.libraryLookup(Path.of(args[1]), library).findOrThrow("meshopt_partitionClusters");
            var fn = Linker.nativeLinker().downcallHandle(symbol, FunctionDescriptor.of(JAVA_LONG, ADDRESS, ADDRESS,
                JAVA_LONG, ADDRESS, JAVA_LONG, ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_LONG));
            for (int i = 3; i < args.length; i++) {
                Path path = Path.of(args[i]);
                String name = path.getFileName().toString().replaceFirst("\\.partition$", "");
                String[] ref = reference.stream().filter(line -> line.startsWith(name + "\t")).findFirst().orElseThrow().split("\t");
                try (var arena = Arena.ofConfined()) {
                    Draw[] draws = read(path, arena);
                    var javaSizes = new TreeMap<Integer,Integer>();
                    var nativeSizes = new TreeMap<Integer,Integer>();
                    var crc = new CRC32C();
                    int clusters = 0, javaGroups = 0, nativeGroups = 0, matches = 0, triangles = 0;
                    for (var d : draws) {
                        var j = d.javaPartition();
                        int n = d.nativePartition(fn);
                        int[] ids = d.output.toArray(JAVA_INT);
                        histogram(j.groups(), j.groupCount(), javaSizes);
                        histogram(ids, n, nativeSizes);
                        for (int k = 0; k < ids.length; k++) {
                            int label = javaGroups + j.groups()[k];
                            if (j.groups()[k] == ids[k]) matches++;
                            for (int bit = 0; bit < 32; bit += 8) crc.update(label >>> bit);
                        }
                        triangles += d.corners.length / 3;
                        clusters += ids.length;
                        javaGroups += j.groupCount();
                        nativeGroups += n;
                    }
                    String hist = String.join(",", nativeSizes.entrySet().stream()
                        .map(e -> e.getKey() + ":" + e.getValue()).toList());
                    if (clusters != Integer.parseInt(ref[1]) || triangles != Integer.parseInt(ref[2])
                        || nativeGroups != Integer.parseInt(ref[3]) || !hist.equals(ref[4]))
                        throw new AssertionError("Input or native result differs from P10 on " + name);
                    double jm = median(javaSizes, javaGroups), nm = median(nativeSizes, nativeGroups);
                    if (Math.abs(javaGroups - nativeGroups) > .02 * nativeGroups || jm != nm)
                        throw new AssertionError("P11 count or median gate failed on " + name);
                    double[] ms = timing ? times(draws, fn) : new double[]{Double.NaN, Double.NaN};
                    System.out.printf(Locale.ROOT, "%s\t%d\t%d\t%.1f\t%.1f\t%d\t%d\tcrc32c=%08x\t%.6f\t%.6f\t%.4f%n",
                        name, javaGroups, nativeGroups, jm, nm, matches, clusters, crc.getValue(), ms[0], ms[1], ms[0]/ms[1]);
                    if (timing && ms[0] > 2 * ms[1])
                        throw new AssertionError("P11 Java/native timing ratio exceeds 2 on " + name);
                }
            }
        }
    }
}
