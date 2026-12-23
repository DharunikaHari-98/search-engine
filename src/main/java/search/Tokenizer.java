package search;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Turns text into search terms: lowercase, no stop words, light suffix stripping. */
public final class Tokenizer {
    private Tokenizer() {}

    public record Token(String term, int position) {}

    private static final Set<String> STOP = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "but", "by", "for", "if", "in", "into", "is", "it",
            "no", "not", "of", "on", "or", "such", "that", "the", "their", "then", "there", "these",
            "they", "this", "to", "was", "will", "with", "he", "she", "his", "her", "had", "have", "i",
            "you", "we", "from", "my", "me", "so", "do", "did", "were", "been", "its", "him");

    /** Stop words are dropped, but they still use up a position, so phrases keep their gaps. */
    public static List<Token> analyze(String text) {
        List<Token> out = new ArrayList<>();
        int pos = 0;
        int n = text.length();
        int i = 0;
        while (i < n) {
            while (i < n && !isWordChar(text.charAt(i))) i++;
            int s = i;
            while (i < n && isWordChar(text.charAt(i))) i++;
            if (i > s) {
                String w = text.substring(s, i).toLowerCase();
                if (!STOP.contains(w) && w.length() > 1) out.add(new Token(stem(w), pos));
                pos++;
            }
        }
        return out;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c);
    }

    /** Very small stemmer: running -> run, stories -> story, walked -> walk. */
    static String stem(String w) {
        int n = w.length();
        if (n > 5 && w.endsWith("ies")) return w.substring(0, n - 3) + "y";
        if (n > 5 && w.endsWith("ing")) return undouble(w.substring(0, n - 3));
        if (n > 4 && w.endsWith("ed")) return undouble(w.substring(0, n - 2));
        if (n > 4 && w.endsWith("es") && (w.endsWith("sses") || w.endsWith("xes") || w.endsWith("ches") || w.endsWith("shes")))
            return w.substring(0, n - 2);
        if (n > 3 && w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us")) return w.substring(0, n - 1);
        return w;
    }

    private static String undouble(String s) {
        int n = s.length();
        if (n > 2 && s.charAt(n - 1) == s.charAt(n - 2) && "bdgmnprt".indexOf(s.charAt(n - 1)) >= 0) return s.substring(0, n - 1);
        return s;
    }
}
