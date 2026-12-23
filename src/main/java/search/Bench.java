package search;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Speed test. Random 1 to 3 word queries from the real vocabulary. */
public final class Bench {
    private Bench() {}

    static List<String> makeQueries(Index idx, int n, long seed) {
        Random r = new Random(seed);
        String[] terms = idx.terms();
        List<String> out = new ArrayList<>();
        while (out.size() < n) {
            int words = 1 + r.nextInt(3);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < words; i++) sb.append(terms[r.nextInt(terms.length)]).append(' ');
            out.add(sb.toString().trim());
        }
        return out;
    }

    public static void run(Path indexFile) throws Exception {
        long t0 = System.nanoTime();
        Index idx = Index.load(indexFile);
        System.out.printf("Loaded index in %d ms: %d documents, %d terms%n", (System.nanoTime() - t0) / 1_000_000, idx.docCount(), idx.termCount());

        List<String> queries = makeQueries(idx, 4000, 42);
        for (String q : queries.subList(0, 500)) idx.search(q, 10, false); // warm up

        long[] lat = new long[queries.size()];
        long start = System.nanoTime();
        for (int i = 0; i < queries.size(); i++) {
            long s = System.nanoTime();
            idx.search(queries.get(i), 10, false);
            lat[i] = System.nanoTime() - s;
        }
        double secs = (System.nanoTime() - start) / 1e9;
        Arrays.sort(lat);
        System.out.printf("1 thread : %d queries, %.0f queries/s, p50 %.2f ms, p95 %.2f ms, p99 %.2f ms%n",
                queries.size(), queries.size() / secs, lat[lat.length / 2] / 1e6, lat[(int) (lat.length * 0.95)] / 1e6,
                lat[(int) (lat.length * 0.99)] / 1e6);

        int threads = Runtime.getRuntime().availableProcessors();
        ExecutorService ex = Executors.newFixedThreadPool(threads);
        AtomicLong done = new AtomicLong();
        long end = System.nanoTime() + 5_000_000_000L;
        long ms = System.nanoTime();
        for (int t = 0; t < threads; t++) {
            final int seed = t;
            ex.submit(() -> {
                List<String> qs = makeQueries(idx, 1000, 100 + seed);
                int i = 0;
                while (System.nanoTime() < end) { idx.search(qs.get(i++ % qs.size()), 10, false); done.incrementAndGet(); }
            });
        }
        ex.shutdown();
        ex.awaitTermination(30, TimeUnit.SECONDS);
        double s2 = (System.nanoTime() - ms) / 1e9;
        System.out.printf("%d threads: %.0f queries/s%n", threads, done.get() / s2);
    }
}
