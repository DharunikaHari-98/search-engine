package search;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read-only search index.
 * Terms are sorted, so a word is found by binary search and a prefix is a range.
 * Each term has a posting list: for every document, the term count and the word positions.
 */
public class Index {
    public record Hit(int doc, String title, double score, String snippet) {}

    public record Result(List<Hit> hits, int totalMatches, String didYouMean, long micros) {}

    private static final double K1 = 1.2, B = 0.75;
    private static final Pattern PHRASE = Pattern.compile("\"([^\"]+)\"");
    private static final int MAGIC = 0x53524348; // "SRCH"

    private final String[] terms;
    private final int[] offsets, docFreq;
    private final byte[] postings;
    private final String[] titles, texts;
    private final int[] lengths;
    private final double avgLen;

    Index(String[] terms, int[] offsets, int[] docFreq, byte[] postings, String[] titles, String[] texts, int[] lengths) {
        this.terms = terms;
        this.offsets = offsets;
        this.docFreq = docFreq;
        this.postings = postings;
        this.titles = titles;
        this.texts = texts;
        this.lengths = lengths;
        long sum = 0;
        for (int l : lengths) sum += l;
        this.avgLen = lengths.length == 0 ? 1 : Math.max(1.0, (double) sum / lengths.length);
    }

    public int docCount() { return titles.length; }
    public int termCount() { return terms.length; }
    public int postingsBytes() { return postings.length; }
    public String[] terms() { return terms; }
    public String title(int doc) { return titles[doc]; }

    // ---------- reading posting lists ----------

    private static final class Postings {
        int[] docs, tfs;
        int[][] pos; // null unless asked for
    }

    private Postings decode(int t, boolean withPositions) {
        Postings p = new Postings();
        int n = docFreq[t];
        p.docs = new int[n];
        p.tfs = new int[n];
        if (withPositions) p.pos = new int[n][];
        int[] at = {offsets[t]};
        int doc = 0;
        for (int i = 0; i < n; i++) {
            doc += VarInt.read(postings, at);
            int tf = VarInt.read(postings, at);
            p.docs[i] = doc;
            p.tfs[i] = tf;
            if (withPositions) {
                int[] ps = new int[tf];
                int cur = 0;
                for (int j = 0; j < tf; j++) { cur += VarInt.read(postings, at); ps[j] = cur; }
                p.pos[i] = ps;
            } else {
                for (int j = 0; j < tf; j++) VarInt.read(postings, at); // skip positions
            }
        }
        return p;
    }

    private int find(String term) {
        int i = Arrays.binarySearch(terms, term);
        return i >= 0 ? i : -1;
    }

    // ---------- search ----------

    /** @param requireAll true = every word must appear (AND). false = any word (OR), best matches first. */
    public Result search(String query, int k, boolean requireAll) {
        long start = System.nanoTime();
        List<String> phraseTexts = new ArrayList<>();
        Matcher m = PHRASE.matcher(query);
        while (m.find()) phraseTexts.add(m.group(1));
        String rest = PHRASE.matcher(query).replaceAll(" ");

        Set<String> wanted = new LinkedHashSet<>();
        Set<String> excluded = new LinkedHashSet<>();
        List<String> rawWords = new ArrayList<>();
        for (String w : rest.trim().split("\\s+")) {
            if (w.isEmpty()) continue;
            if (w.startsWith("-") && w.length() > 1) {
                for (Tokenizer.Token t : Tokenizer.analyze(w.substring(1))) excluded.add(t.term());
            } else {
                for (Tokenizer.Token t : Tokenizer.analyze(w)) wanted.add(t.term());
                rawWords.add(w.toLowerCase());
            }
        }

        // 1. phrases: documents where the words sit side by side
        Set<Integer> phraseDocs = null;
        Set<Integer> scoringIdx = new LinkedHashSet<>();
        boolean impossible = false;
        for (String ph : phraseTexts) {
            List<Tokenizer.Token> toks = Tokenizer.analyze(ph);
            if (toks.isEmpty()) continue;
            rawWords.addAll(Arrays.asList(ph.toLowerCase().split("\\s+")));
            Set<Integer> docs = phraseMatches(toks);
            if (docs == null) { impossible = true; continue; }
            for (Tokenizer.Token t : toks) scoringIdx.add(find(t.term()));
            if (phraseDocs == null) phraseDocs = docs; else phraseDocs.retainAll(docs);
        }

        // 2. plain words; a word not in the index gets a spelling fix
        String didYouMean = null;
        List<String> fixed = new ArrayList<>();
        boolean corrected = false;
        for (String w : wanted) {
            int idx = find(w);
            if (idx < 0) {
                idx = closest(w);
                if (idx >= 0) { corrected = true; fixed.add(terms[idx]); } else fixed.add(w);
            } else {
                fixed.add(w);
            }
            if (idx >= 0) scoringIdx.add(idx);
            else if (requireAll) impossible = true;
        }
        if (corrected) didYouMean = String.join(" ", fixed);

        if (impossible || scoringIdx.isEmpty()) {
            return new Result(List.of(), 0, didYouMean, (System.nanoTime() - start) / 1000);
        }

        // 3. score with BM25
        int n = titles.length;
        Map<Integer, double[]> acc = new HashMap<>(); // doc -> {score, matchedWords}
        for (int t : scoringIdx) {
            double idf = Math.log(1 + (n - docFreq[t] + 0.5) / (docFreq[t] + 0.5));
            Postings p = decode(t, false);
            for (int i = 0; i < p.docs.length; i++) {
                int d = p.docs[i];
                double tf = p.tfs[i];
                double norm = tf * (K1 + 1) / (tf + K1 * (1 - B + B * lengths[d] / avgLen));
                double[] a = acc.computeIfAbsent(d, x -> new double[2]);
                a[0] += idf * norm;
                a[1] += 1;
            }
        }

        // 4. remove excluded documents
        Set<Integer> bad = new HashSet<>();
        for (String ex : excluded) {
            int idx = find(ex);
            if (idx >= 0) for (int d : decode(idx, false).docs) bad.add(d);
        }

        // 5. keep the best k (min-heap)
        int need = scoringIdx.size();
        PriorityQueue<double[]> heap = new PriorityQueue<>((x, y) -> Double.compare(x[0], y[0]));
        int total = 0;
        for (Map.Entry<Integer, double[]> e : acc.entrySet()) {
            int d = e.getKey();
            if (bad.contains(d)) continue;
            if (phraseDocs != null && !phraseDocs.contains(d)) continue;
            if (requireAll && e.getValue()[1] < need) continue;
            total++;
            double[] item = {e.getValue()[0], d};
            if (heap.size() < k) heap.add(item);
            else if (item[0] > heap.peek()[0]) { heap.poll(); heap.add(item); }
        }
        double[][] top = heap.toArray(new double[0][]);
        Arrays.sort(top, (x, y) -> Double.compare(y[0], x[0]));
        List<Hit> hits = new ArrayList<>();
        for (double[] item : top) {
            int d = (int) item[1];
            hits.add(new Hit(d, titles[d], item[0], snippet(d, rawWords)));
        }
        return new Result(hits, total, didYouMean, (System.nanoTime() - start) / 1000);
    }

    /** Documents where the phrase words appear in a row. Null if a word is not in the index. */
    private Set<Integer> phraseMatches(List<Tokenizer.Token> toks) {
        int m = toks.size();
        Postings[] ps = new Postings[m];
        for (int i = 0; i < m; i++) {
            int idx = find(toks.get(i).term());
            if (idx < 0) return null;
            ps[i] = decode(idx, true);
        }
        Set<Integer> out = new HashSet<>();
        Map<Integer, Integer>[] where = new Map[m]; // doc -> index in that posting list
        for (int i = 0; i < m; i++) {
            where[i] = new HashMap<>();
            for (int j = 0; j < ps[i].docs.length; j++) where[i].put(ps[i].docs[j], j);
        }
        outer:
        for (int j = 0; j < ps[0].docs.length; j++) {
            int doc = ps[0].docs[j];
            for (int i = 1; i < m; i++) if (!where[i].containsKey(doc)) continue outer;
            for (int start : ps[0].pos[j]) {
                boolean ok = true;
                for (int i = 1; i < m && ok; i++) {
                    int want = start + toks.get(i).position() - toks.get(0).position();
                    ok = Arrays.binarySearch(ps[i].pos[where[i].get(doc)], want) >= 0;
                }
                if (ok) { out.add(doc); break; }
            }
        }
        return out;
    }

    // ---------- spelling and suggestions ----------

    /** Closest known term within 1 edit (short words) or 2 edits (long words). -1 if none. */
    int closest(String word) {
        int maxD = word.length() <= 2 ? 0 : word.length() <= 5 ? 1 : 2;
        if (maxD == 0) return -1;
        int best = -1, bestD = maxD + 1;
        for (int i = 0; i < terms.length; i++) {
            String t = terms[i];
            if (Math.abs(t.length() - word.length()) > maxD) continue;
            int d = editDistance(word, t, maxD);
            if (d < bestD || (d == bestD && best >= 0 && docFreq[i] > docFreq[best])) { best = i; bestD = d; }
        }
        return bestD <= maxD ? best : -1;
    }

    /** Levenshtein distance. Gives up early (returns max+1) once it must exceed max. */
    static int editDistance(String a, String b, int max) {
        int n = a.length(), m = b.length();
        int[] prev = new int[m + 1], cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            int rowMin = cur[0];
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                rowMin = Math.min(rowMin, cur[j]);
            }
            if (rowMin > max) return max + 1;
            int[] tmp = prev; prev = cur; cur = tmp;
        }
        return prev[m];
    }

    /** Words that start with the prefix, most common first. */
    public List<String> suggest(String prefix, int limit) {
        String p = prefix.toLowerCase();
        int i = Arrays.binarySearch(terms, p);
        if (i < 0) i = -i - 1;
        PriorityQueue<Integer> heap = new PriorityQueue<>((x, y) -> Integer.compare(docFreq[x], docFreq[y]));
        for (int j = i; j < terms.length && terms[j].startsWith(p); j++) {
            if (heap.size() < limit) heap.add(j);
            else if (docFreq[j] > docFreq[heap.peek()]) { heap.poll(); heap.add(j); }
        }
        List<Integer> idx = new ArrayList<>(heap);
        idx.sort((x, y) -> Integer.compare(docFreq[y], docFreq[x]));
        List<String> out = new ArrayList<>();
        for (int j : idx) out.add(terms[j]);
        return out;
    }

    private String snippet(int doc, List<String> words) {
        String text = texts[doc];
        String lower = text.toLowerCase();
        int at = -1;
        for (String w : words) {
            String base = w.replaceAll("[^a-z0-9]", "");
            if (base.length() < 2) continue;
            int i = lower.indexOf(base);
            if (i >= 0 && (at < 0 || i < at)) at = i;
        }
        int s = Math.max(0, (at < 0 ? 0 : at) - 70);
        int e = Math.min(text.length(), s + 200);
        return (s > 0 ? "..." : "") + text.substring(s, e).replaceAll("\\s+", " ").trim() + (e < text.length() ? "..." : "");
    }

    // ---------- save and load ----------

    public void save(Path file) throws IOException {
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file), 1 << 16))) {
            o.writeInt(MAGIC);
            o.writeInt(titles.length);
            for (int d = 0; d < titles.length; d++) {
                writeString(o, titles[d]);
                writeString(o, texts[d]);
                o.writeInt(lengths[d]);
            }
            o.writeInt(terms.length);
            for (int t = 0; t < terms.length; t++) {
                writeString(o, terms[t]);
                o.writeInt(docFreq[t]);
                o.writeInt(offsets[t]);
            }
            o.writeInt(offsets[terms.length]);
            o.writeInt(postings.length);
            o.write(postings);
        }
    }

    public static Index load(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 1 << 16))) {
            if (in.readInt() != MAGIC) throw new IOException("not an index file");
            int n = in.readInt();
            String[] titles = new String[n], texts = new String[n];
            int[] lengths = new int[n];
            for (int d = 0; d < n; d++) {
                titles[d] = readString(in);
                texts[d] = readString(in);
                lengths[d] = in.readInt();
            }
            int tn = in.readInt();
            String[] terms = new String[tn];
            int[] df = new int[tn], off = new int[tn + 1];
            for (int t = 0; t < tn; t++) {
                terms[t] = readString(in);
                df[t] = in.readInt();
                off[t] = in.readInt();
            }
            off[tn] = in.readInt();
            byte[] post = new byte[in.readInt()];
            in.readFully(post);
            return new Index(terms, off, df, post, titles, texts, lengths);
        }
    }

    private static void writeString(DataOutputStream o, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        o.writeInt(b.length);
        o.write(b);
    }

    private static String readString(DataInputStream in) throws IOException {
        byte[] b = new byte[in.readInt()];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }
}
