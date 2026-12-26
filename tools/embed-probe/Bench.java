import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;

/** Today's vector search, as Retriever.topK does it: every vector in one float array, a dot product
 *  with each, then all indices sorted by score (boxed, like Kotlin's sortedByDescending). Runs on the
 *  emulator's own Java runtime (ART). Usage: Bench FILE N DIM */
public class Bench {
    public static void main(String[] a) throws Exception {
        String file = a[0]; int n = Integer.parseInt(a[1]); int dim = Integer.parseInt(a[2]);
        long t0 = System.nanoTime();
        float[] data;
        try {
            data = new float[n * dim];
        } catch (OutOfMemoryError e) {
            System.out.println("{\"n\":" + n + ",\"dim\":" + dim + ",\"error\":\"out of memory for " + (4L * n * dim / 1000000) + " MB\"}"); return;
        }
        try (FileChannel ch = new FileInputStream(file).getChannel()) {
            ByteBuffer bb = ByteBuffer.allocateDirect(1 << 22).order(ByteOrder.LITTLE_ENDIAN); int off = 0;
            while (off < data.length) {
                bb.clear(); int r = ch.read(bb); if (r <= 0) break; bb.flip();
                FloatBuffer fb = bb.asFloatBuffer(); int k = Math.min(fb.remaining(), data.length - off); fb.get(data, off, k); off += k;
            }
        }
        double loadMs = (System.nanoTime() - t0) / 1e6;
        float[] q = new float[dim]; System.arraycopy(data, 7 * dim, q, 0, dim);
        double[] full = new double[5], part = new double[5];
        for (int rep = 0; rep < 5; rep++) {
            long s0 = System.nanoTime();
            final float[] sims = new float[n];
            for (int i = 0; i < n; i++) { float s = 0f; int b = i * dim; for (int j = 0; j < dim; j++) s += data[b + j] * q[j]; sims[i] = s; }
            long s1 = System.nanoTime();
            Integer[] idx = new Integer[n]; for (int i = 0; i < n; i++) idx[i] = i;
            Arrays.sort(idx, (x, y) -> Float.compare(sims[y], sims[x]));
            long s2 = System.nanoTime();
            full[rep] = (s2 - s0) / 1e6; part[rep] = (s1 - s0) / 1e6;
            if (idx[0] != 7) System.out.println("warning: top is " + idx[0]);
        }
        Arrays.sort(full); Arrays.sort(part);
        Runtime rt = Runtime.getRuntime();
        System.out.println("{\"n\":" + n + ",\"dim\":" + dim + ",\"load_ms\":" + Math.round(loadMs) + ",\"search_ms_median\":" + Math.round(full[2])
            + ",\"dot_products_ms_median\":" + Math.round(part[2]) + ",\"heap_max_mb\":" + rt.maxMemory() / 1048576 + "}");
    }
}
