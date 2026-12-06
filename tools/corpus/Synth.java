import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Streaming binary PLY generator. Vertex order and arithmetic are independent of machine size. */
public class Synth {
    private static final double TAU = 2 * StrictMath.PI;

    public static void main(String[] args) throws IOException {
        if (args.length != 3) throw new IllegalArgumentException("Usage: java Synth.java sphere|heightfield targetTriangles output.ply");
        int target = Integer.parseInt(args[1]);
        if (target < 16 || target > 1_000_000_000) throw new IllegalArgumentException("target must be in [16, 1000000000]");
        try (Ply out = new Ply(Path.of(args[2]))) {
            switch (args[0]) {
                case "sphere" -> sphere(out, target);
                case "heightfield" -> heightfield(out, target);
                default -> throw new IllegalArgumentException("Unknown generator " + args[0]);
            }
        }
    }

    private static void sphere(Ply out, int target) throws IOException {
        int sectors = (int) StrictMath.ceil(StrictMath.sqrt(target));
        int rings = Math.ceilDiv(target, 2 * sectors);
        int stride = sectors + 1, north = 0, south = 1 + stride * rings;
        out.header(south + 1, 2 * sectors * rings);
        out.vertex(0, 1, 0, 0, 1, 0, 0.5, 0);
        // Longitude is exactly zero at both copies of the UV seam.
        double[] cos = new double[stride], sin = new double[stride];
        for (int i = 0; i <= sectors; ++i) {
            double angle = TAU * (i % sectors) / sectors;
            cos[i] = StrictMath.cos(angle);
            sin[i] = StrictMath.sin(angle);
        }
        for (int j = 1; j <= rings; ++j) {
            double v = (double) j / (rings + 1);
            double y = StrictMath.cos(StrictMath.PI * v), radial = StrictMath.sin(StrictMath.PI * v);
            for (int i = 0; i <= sectors; ++i) {
                double x = radial * cos[i], z = radial * sin[i];
                // Smooth band-limited displacement and its analytic gradient.
                double a = 7*x + 3*y, b = 5*z - 2*x, c = 9*y + z;
                double sa = StrictMath.sin(a), sb = StrictMath.sin(b), sc = StrictMath.sin(c);
                double ca = StrictMath.cos(a), cb = StrictMath.cos(b), cc = StrictMath.cos(c);
                double r = 1 + 0.06 * sa*sb*sc;
                double gx = 0.06 * sc * (7*ca*sb - 2*sa*cb);
                double gy = 0.06 * sb * (3*ca*sc + 9*sa*cc);
                double gz = 0.06 * sa * (5*cb*sc + sb*cc);
                double scale = r + x*gx + y*gy + z*gz;
                double nx = scale*x - gx, ny = scale*y - gy, nz = scale*z - gz;
                double len = StrictMath.sqrt(nx*nx + ny*ny + nz*nz);
                out.vertex(x*r, y*r, z*r, nx/len, ny/len, nz/len, (double)i/sectors, v);
            }
        }
        out.vertex(0, -1, 0, 0, -1, 0, 0.5, 1);
        for (int i = 0; i < sectors; ++i) out.face(north, 2+i, 1+i);
        for (int j = 0; j < rings-1; ++j) {
            for (int i = 0; i < sectors; ++i) {
                int a = 1+j*stride+i, b = a+stride;
                out.face(a, a+1, b);
                out.face(a+1, b+1, b);
            }
        }
        for (int i = 0; i < sectors; ++i) out.face(south, south-stride+i, south-stride+i+1);
    }

    private static boolean hole(int x, int z) {
        return x % 31 >= 8 && x % 31 < 12 && z % 31 >= 8 && z % 31 < 12;
    }

    private static void heightfield(Ply out, int target) throws IOException {
        int cells = (int)StrictMath.ceil(StrictMath.sqrt(target / (2.0 * (1-16.0/961))));
        int side = cells+1, omitted = 4*(cells/31) + Math.clamp(cells%31-8, 0, 4);
        out.header(side*side, 2*(cells*cells - omitted*omitted));
        for (int z = 0; z <= cells; ++z) {
            double v = (double)z/cells;
            for (int x = 0; x <= cells; ++x) {
                double u = (double)x/cells;
                double h = 0.05 * StrictMath.sin(12*u) * StrictMath.cos(9*v);
                double nx = -0.6 * StrictMath.cos(12*u) * StrictMath.cos(9*v);
                double nz = 0.45 * StrictMath.sin(12*u) * StrictMath.sin(9*v);
                double len = StrictMath.sqrt(1 + nx*nx + nz*nz);
                out.vertex(u,h,v, nx/len,1/len,nz/len, u,v);
            }
        }
        for (int z = 0; z < cells; ++z)
            for (int x = 0; x < cells; ++x) {
                if (hole(x,z)) continue;
                int a = z*side+x, b = a+side;
                out.face(a,b,a+1);
                out.face(a+1,b,b+1);
            }
    }

    private static final class Ply implements Closeable {
        final OutputStream stream;
        Ply(Path path) throws IOException { stream = new BufferedOutputStream(Files.newOutputStream(path), 1<<20); }
        void header(int vertices, int faces) throws IOException {
            String h = "ply\nformat binary_little_endian 1.0\nelement vertex " + vertices + "\n";
            for (String property : new String[]{"x","y","z","nx","ny","nz","u","v"}) h += "property float "+property+"\n";
            h += "element face " + faces + "\nproperty list uchar int vertex_indices\nend_header\n";
            stream.write(h.getBytes(StandardCharsets.US_ASCII));
        }
        void word(int w) throws IOException { stream.write(w); stream.write(w>>>8); stream.write(w>>>16); stream.write(w>>>24); }
        void scalar(double x) throws IOException { word(Float.floatToRawIntBits((float)x)); }
        void vertex(double x,double y,double z,double nx,double ny,double nz,double u,double v) throws IOException {
            scalar(x); scalar(y); scalar(z); scalar(nx); scalar(ny); scalar(nz); scalar(u); scalar(v);
        }
        void face(int a, int b, int c) throws IOException { stream.write(3); word(a); word(b); word(c); }
        public void close() throws IOException { stream.close(); }
    }
}
