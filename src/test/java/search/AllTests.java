package search;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Plain test runner. No test library needed. Exit code 1 if a test fails. */
public class AllTests {
    static int failed = 0, passed = 0;

    static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    static Index small() {
        IndexBuilder b = new IndexBuilder();
        b.add("d0", "The cat sat on the mat.");
        b.add("d1", "Dog dog dog barks loudly at the cat.");
        b.add("d2", "A cat and a dog play together.");
        b.add("d3", "The quick brown fox jumps over the lazy dog.");
        b.add("d4", "A brown quick fox is not the same.");
        return b.build();
    }

    static List<String> titles(Index.Result r) { return r.hits().stream().map(Index.Hit::title).toList(); }

    public static void main(String[] args) throws Exception {
        // tokenizer
        check("tokenizer drops stop words and keeps gaps",
                Tokenizer.analyze("the cat sat").size() == 2 && Tokenizer.analyze("the cat sat").get(0).position() == 1);
        check("stemmer", Tokenizer.stem("running").equals("run") && Tokenizer.stem("stories").equals("story")
                && Tokenizer.stem("walked").equals("walk") && Tokenizer.stem("cats").equals("cat") && Tokenizer.stem("glass").equals("glass"));

        // varint
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int[] vals = {0, 1, 127, 128, 300, 16384, 2_000_000_000};
        for (int v : vals) VarInt.write(o, v);
        int[] at = {0};
        boolean ok = true;
        for (int v : vals) ok &= VarInt.read(o.toByteArray(), at) == v;
        check("varint round trip", ok && o.size() == 1 + 1 + 1 + 2 + 2 + 3 + 5);

        Index idx = small();
        check("index counts", idx.docCount() == 5 && idx.termCount() > 5);

        // ranking
        Index.Result r = idx.search("dog", 10, false);
        check("more mentions ranks first", r.hits().get(0).title().equals("d1"));
        check("all matching docs found", r.totalMatches() == 3);
        check("AND needs every word", titles(idx.search("cat dog", 10, true)).containsAll(List.of("d1", "d2"))
                && idx.search("cat dog", 10, true).totalMatches() == 2);
        check("OR finds any word", idx.search("mat fox", 10, false).totalMatches() == 3);
        check("exclude word", !titles(idx.search("cat -dog", 10, false)).contains("d1") && titles(idx.search("cat -dog", 10, false)).contains("d0"));

        // phrase
        check("phrase needs words side by side", titles(idx.search("\"quick brown\"", 10, false)).equals(List.of("d3")));
        check("phrase with stop word gap", idx.search("\"lazy dog\"", 10, false).totalMatches() == 1);
        check("phrase not found", idx.search("\"brown cat\"", 10, false).totalMatches() == 0);

        // spelling
        Index.Result typo = idx.search("catt", 10, false);
        check("typo is fixed and still finds docs", "cat".equals(typo.didYouMean()) && typo.totalMatches() == 3);
        check("edit distance", Index.editDistance("kitten", "sitting", 5) == 3 && Index.editDistance("abc", "abc", 2) == 0
                && Index.editDistance("abcdef", "uvwxyz", 2) == 3);
        check("nonsense word finds nothing", idx.search("zzzzqqqq", 10, false).totalMatches() == 0);

        // suggestions
        check("prefix suggestions", idx.suggest("br", 5).containsAll(List.of("brown", "barks")) == false
                && idx.suggest("br", 5).contains("brown"));

        // save and load
        Path f = Files.createTempFile("idx", ".bin");
        try {
            idx.save(f);
            Index back = Index.load(f);
            check("save and load gives same answers", titles(back.search("cat", 10, false)).equals(titles(idx.search("cat", 10, false)))
                    && back.docCount() == idx.docCount() && back.termCount() == idx.termCount());
        } finally {
            Files.deleteIfExists(f);
        }

        // passages
        IndexBuilder b = new IndexBuilder();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 10; i++) text.append("word ".repeat(40)).append("\n\n");
        check("book is cut into passages", Corpus.addPassages(b, "Book", text.toString(), 100) >= 3);

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
