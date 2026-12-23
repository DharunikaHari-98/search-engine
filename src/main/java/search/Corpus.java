package search;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Reads text books from a folder and cuts them into passages of about 150 words. Each passage is one document. */
public final class Corpus {
    private Corpus() {}

    public static Index buildFromDir(Path dir, int wordsPerDoc) throws IOException {
        IndexBuilder b = new IndexBuilder();
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(p -> p.toString().endsWith(".txt")).sorted().toList();
        }
        for (Path f : files) addBook(b, f, wordsPerDoc);
        return b.build();
    }

    static void addBook(IndexBuilder b, Path file, int wordsPerDoc) throws IOException {
        String all = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        int nl = all.indexOf('\n');
        String title = (nl > 0 ? all.substring(0, nl) : file.getFileName().toString()).trim();
        String body = nl > 0 ? all.substring(nl + 1) : all;
        // cut off the Project Gutenberg header and footer
        int s = body.indexOf("*** START OF");
        if (s >= 0) { int e = body.indexOf('\n', s); body = body.substring(e < 0 ? s : e + 1); }
        int e = body.indexOf("*** END OF");
        if (e >= 0) body = body.substring(0, e);
        addPassages(b, title, body, wordsPerDoc);
    }

    public static int addPassages(IndexBuilder b, String title, String body, int wordsPerDoc) {
        int count = 0, words = 0;
        StringBuilder cur = new StringBuilder();
        List<String> paragraphs = new ArrayList<>();
        for (String p : body.replace("\r", "").split("\n\\s*\n")) paragraphs.add(p);
        for (String p : paragraphs) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            cur.append(t).append("\n\n");
            words += t.split("\\s+").length;
            if (words >= wordsPerDoc) {
                b.add(title + " #" + (++count), cur.toString());
                cur.setLength(0);
                words = 0;
            }
        }
        if (words >= wordsPerDoc / 3) b.add(title + " #" + (++count), cur.toString());
        return count;
    }
}
