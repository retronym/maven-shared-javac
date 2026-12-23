import java.lang.management.*;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.spi.FileSystemProvider;
import java.util.*;

/**
 * What opening and closing the JARs of a class path is made of. The JARs are read before they are timed.
 *
 *   java OpenCost.java <file with a class path> <zipinfo-time: true before JDK 25, else false> <warm-up rounds> <rounds>
 */
public class OpenCost {
    interface Step { void run(Path jar) throws Exception; }
    static final com.sun.management.ThreadMXBean T = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    static byte[] buf = new byte[1 << 26];
    static final FileSystemProvider ZIP = FileSystemProvider.installedProviders().stream().filter(p -> p.getScheme().equals("jar")).findFirst().get();
    static final List<FileSystem> open = new ArrayList<>();
    static long directoryBytes;

    /** Reads what zipfs reads to find the entries: the end of the file, then the central directory. */
    static void directory(Path jar) throws Exception {
        try (FileChannel ch = FileChannel.open(jar)) {
            long size = ch.size();
            int tail = (int) Math.min(size, 8192);
            read(ch, tail, size - tail);
            int e = tail - 22;
            while (!(buf[e] == 'P' && buf[e + 1] == 'K' && buf[e + 2] == 5 && buf[e + 3] == 6)) e--;
            int len = i(e + 12); long off = i(e + 16) & 0xffffffffL;
            read(ch, len, off);
            directoryBytes += len;
        }
    }
    static int i(int p) { return buf[p] & 255 | (buf[p + 1] & 255) << 8 | (buf[p + 2] & 255) << 16 | (buf[p + 3] & 255) << 24; }
    static void read(FileChannel ch, int n, long at) throws Exception {
        ByteBuffer b = ByteBuffer.wrap(buf, 0, n);
        while (b.hasRemaining() && ch.read(b, at + b.position()) > 0);
    }

    public static void main(String[] a) throws Exception {
        List<Path> jars = new ArrayList<>();
        for (String s : Files.readString(Path.of(a[0])).trim().split(":")) jars.add(Path.of(s));
        Map<String, Step> steps = new LinkedHashMap<>();
        steps.put("read attributes", j -> Files.readAttributes(j, java.nio.file.attribute.BasicFileAttributes.class));
        steps.put("resolve the real path", j -> j.toRealPath());
        steps.put("open and close the file", j -> FileChannel.open(j).close());
        steps.put("... and read the directory", OpenCost::directory);
        steps.put("open the zip file system", j -> open.add(ZIP.newFileSystem(j, Map.of("releaseVersion", "17", "zipinfo-time", a[1]))));
        steps.put("list all its packages", null);
        steps.put("close it", null);
        int warm = Integer.parseInt(a[2]), n = Integer.parseInt(a[3]);
        Map<String, double[][]> r = new LinkedHashMap<>();
        for (int k = -warm; k < n; k++) {
            for (var s : steps.entrySet()) {
                long w = System.nanoTime(), c = T.getCurrentThreadCpuTime(), u = T.getCurrentThreadUserTime(), al = T.getCurrentThreadAllocatedBytes();
                if (s.getKey().equals("close it")) { for (FileSystem f : open) f.close(); }
                else if (s.getKey().equals("list all its packages")) { for (FileSystem f : open) try (var st = Files.walk(f.getPath("/"))) { st.filter(Files::isDirectory).count(); } }
                else for (Path j : jars) s.getValue().run(j);
                double[] v = {System.nanoTime() - w, T.getCurrentThreadCpuTime() - c, T.getCurrentThreadUserTime() - u, T.getCurrentThreadAllocatedBytes() - al};
                if (k >= 0) r.computeIfAbsent(s.getKey(), x -> new double[n][])[k] = v;
            }
            open.clear();
        }
        System.out.printf("%d JARs, directories %.1f MB; median of %d, per class path%n", jars.size(), directoryBytes / 1e6 / (warm + n), n);
        System.out.printf("%-30s %8s %8s %8s %8s %8s%n", "", "wall ms", "user ms", "sys ms", "waiting", "MB");
        r.forEach((k, v) -> {
            double w = med(v, 0) / 1e6, c = med(v, 1) / 1e6, u = med(v, 2) / 1e6;
            System.out.printf("%-30s %8.2f %8.2f %8.2f %8.2f %8.1f%n", k, w, u, c - u, w - c, med(v, 3) / 1e6);
        });
    }
    static double med(double[][] v, int f) { double[] x = Arrays.stream(v).mapToDouble(e -> e[f]).sorted().toArray(); return x[x.length / 2]; }
}
