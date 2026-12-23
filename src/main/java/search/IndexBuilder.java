package search;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Collects documents, then builds the compressed index. */
public class IndexBuilder {
    /** Growable int array. */
    private static final class IntList {
        int[] a = new int[4];
        int n;
        void add(int v) {
            if (n == a.length) a = Arrays.copyOf(a, n * 2);
            a[n++] = v;
        }
    }

    private static final class TermData {
        final IntList docs = new IntList();
        final IntList tfs = new IntList();
        final IntList positions = new IntList(); // all positions of all docs, in order
    }

    private final Map<String, TermData> terms = new HashMap<>();
    private final List<String> titles = new ArrayList<>();
    private final List<String> texts = new ArrayList<>();
    private final IntList lengths = new IntList();

    public int add(String title, String text) {
        int doc = titles.size();
        titles.add(title);
        texts.add(text);
        List<Tokenizer.Token> tokens = Tokenizer.analyze(text);
        lengths.add(tokens.size());
        // group this document's positions by term
        Map<String, IntList> local = new HashMap<>();
        for (Tokenizer.Token t : tokens) local.computeIfAbsent(t.term(), k -> new IntList()).add(t.position());
        for (Map.Entry<String, IntList> e : local.entrySet()) {
            TermData td = terms.computeIfAbsent(e.getKey(), k -> new TermData());
            td.docs.add(doc);
            td.tfs.add(e.getValue().n);
            for (int i = 0; i < e.getValue().n; i++) td.positions.add(e.getValue().a[i]);
        }
        return doc;
    }

    public Index build() {
        String[] sorted = terms.keySet().toArray(new String[0]);
        Arrays.sort(sorted);
        int[] offsets = new int[sorted.length + 1];
        int[] docFreq = new int[sorted.length];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int t = 0; t < sorted.length; t++) {
            TermData td = terms.get(sorted[t]);
            offsets[t] = out.size();
            docFreq[t] = td.docs.n;
            int prevDoc = 0, p = 0;
            for (int i = 0; i < td.docs.n; i++) {
                VarInt.write(out, td.docs.a[i] - prevDoc); // doc ids go up, so store the gap
                prevDoc = td.docs.a[i];
                int tf = td.tfs.a[i];
                VarInt.write(out, tf);
                int prevPos = 0;
                for (int j = 0; j < tf; j++) {
                    int pos = td.positions.a[p++];
                    VarInt.write(out, pos - prevPos); // positions go up too
                    prevPos = pos;
                }
            }
        }
        offsets[sorted.length] = out.size();
        return new Index(sorted, offsets, docFreq, out.toByteArray(),
                titles.toArray(new String[0]), texts.toArray(new String[0]), Arrays.copyOf(lengths.a, lengths.n));
    }
}
