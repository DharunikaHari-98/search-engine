package search;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * index  corpusDir indexFile     build and save an index
 * search indexFile "query"       search from the terminal
 * serve  indexFile [port]        web page + JSON API
 * bench  indexFile               speed test
 */
public class Main {
    public static void main(String[] a) throws Exception {
        if (a.length < 2) { usage(); return; }
        switch (a[0]) {
            case "index" -> {
                long t0 = System.nanoTime();
                Index idx = Corpus.buildFromDir(Path.of(a[1]), 150);
                double s = (System.nanoTime() - t0) / 1e9;
                idx.save(Path.of(a[2]));
                long textBytes = 0;
                for (int d = 0; d < idx.docCount(); d++) textBytes += idx.title(d).length();
                System.out.printf("Indexed %d documents, %d terms in %.1f s (%.0f docs/s)%n", idx.docCount(), idx.termCount(), s, idx.docCount() / s);
                System.out.printf("Posting lists: %.1f MB. File: %.1f MB%n", idx.postingsBytes() / 1e6, Files.size(Path.of(a[2])) / 1e6);
            }
            case "search" -> {
                Index idx = Index.load(Path.of(a[1]));
                Index.Result r = idx.search(a.length > 2 ? a[2] : "", 5, false);
                if (r.didYouMean() != null) System.out.println("Did you mean: " + r.didYouMean());
                System.out.println(r.totalMatches() + " matches in " + r.micros() + " us");
                for (Index.Hit h : r.hits()) System.out.printf("%.2f  %s%n    %s%n", h.score(), h.title(), h.snippet());
            }
            case "serve" -> serve(Index.load(Path.of(a[1])), a.length > 2 ? Integer.parseInt(a[2]) : 8095);
            case "bench" -> Bench.run(Path.of(a[1]));
            default -> usage();
        }
    }

    static void usage() {
        System.out.println("usage: index <corpusDir> <indexFile> | search <indexFile> <query> | serve <indexFile> [port] | bench <indexFile>");
    }

    static void serve(Index idx, int port) throws IOException {
        // Local only by default. In a container set BIND_ADDRESS=0.0.0.0.
        String bind = System.getenv("BIND_ADDRESS") == null ? "127.0.0.1" : System.getenv("BIND_ADDRESS");
        HttpServer s = HttpServer.create(new InetSocketAddress(bind, port), 0);
        s.setExecutor(Executors.newFixedThreadPool(8));
        s.createContext("/", ex -> {
            if (!ex.getRequestURI().getPath().equals("/")) { send(ex, 404, "text/plain", "not found"); return; }
            send(ex, 200, "text/html; charset=utf-8", PAGE);
        });
        s.createContext("/search", ex -> {
            Map<String, String> q = params(ex);
            int k = (int) Math.max(1, Math.min(50, parseLong(q.get("k"), 10)));
            Index.Result r = idx.search(q.getOrDefault("q", ""), k, "and".equals(q.get("mode")));
            StringBuilder sb = new StringBuilder("{\"total\":" + r.totalMatches() + ",\"micros\":" + r.micros());
            sb.append(",\"didYouMean\":").append(r.didYouMean() == null ? "null" : "\"" + esc(r.didYouMean()) + "\"").append(",\"hits\":[");
            for (int i = 0; i < r.hits().size(); i++) {
                Index.Hit h = r.hits().get(i);
                if (i > 0) sb.append(',');
                sb.append("{\"title\":\"").append(esc(h.title())).append("\",\"score\":").append(String.format("%.3f", h.score()))
                  .append(",\"snippet\":\"").append(esc(h.snippet())).append("\"}");
            }
            send(ex, 200, "application/json", sb.append("]}").toString());
        });
        s.createContext("/suggest", ex -> {
            List<String> sug = idx.suggest(params(ex).getOrDefault("prefix", ""), 8);
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < sug.size(); i++) sb.append(i > 0 ? "," : "").append('"').append(esc(sug.get(i))).append('"');
            send(ex, 200, "application/json", sb.append("]").toString());
        });
        s.createContext("/stats", ex -> send(ex, 200, "application/json",
                "{\"documents\":" + idx.docCount() + ",\"terms\":" + idx.termCount() + ",\"postingsBytes\":" + idx.postingsBytes() + "}"));
        s.start();
        System.out.println("Search engine on http://" + bind + ":" + port + " (" + idx.docCount() + " documents)");
    }

    static long parseLong(String v, long d) {
        try { return v == null ? d : Long.parseLong(v); } catch (NumberFormatException e) { return d; }
    }

    static Map<String, String> params(HttpExchange ex) {
        Map<String, String> m = new HashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null) return m;
        for (String kv : raw.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0) m.put(URLDecoder.decode(kv.substring(0, i), StandardCharsets.UTF_8), URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    static String esc(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); }
            }
        }
        return sb.toString();
    }

    static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(code, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    // The page builds results with textContent, never innerHTML, so text from documents cannot run as script.
    static final String PAGE = """
<!doctype html><meta charset=utf-8><title>Mini Search</title>
<style>body{font-family:sans-serif;max-width:760px;margin:30px auto;padding:0 12px}input{width:100%;padding:10px;font-size:18px}
.h{margin:14px 0}.t{font-weight:bold}.s{color:#444}.m{color:#888;font-size:13px}#sg span{margin-right:10px;color:#06c;cursor:pointer}</style>
<h2>Mini Search Engine</h2>
<input id=q placeholder='try: whale, "white whale", ghost -christmas, or a typo like frankensten' autofocus>
<div id=sg></div><div id=dm></div><div class=m id=info></div><div id=out></div>
<script>
const q=document.getElementById('q');let tm;
function el(tag,cls,txt){const e=document.createElement(tag);if(cls)e.className=cls;e.textContent=txt;return e}
async function go(){const v=q.value.trim();const out=document.getElementById('out');out.replaceChildren();
 document.getElementById('dm').replaceChildren();if(!v){document.getElementById('info').textContent='';return}
 const r=await (await fetch('/search?k=10&q='+encodeURIComponent(v))).json();
 document.getElementById('info').textContent=r.total+' matches in '+(r.micros/1000).toFixed(2)+' ms';
 if(r.didYouMean){const d=el('a','', 'Did you mean: '+r.didYouMean);d.style.cursor='pointer';d.onclick=()=>{q.value=r.didYouMean;go()};document.getElementById('dm').append(d)}
 for(const h of r.hits){const d=el('div','h');d.append(el('div','t',h.title+'  ('+h.score+')'),el('div','s',h.snippet));out.append(d)}}
async function sug(){const w=q.value.split(/\\s+/).pop();const sg=document.getElementById('sg');sg.replaceChildren();if(w.length<2)return;
 const r=await (await fetch('/suggest?prefix='+encodeURIComponent(w))).json();
 for(const x of r){const s=el('span','',x);s.onclick=()=>{const p=q.value.split(/\\s+/);p[p.length-1]=x;q.value=p.join(' ')+' ';go()};sg.append(s)}}
q.addEventListener('input',()=>{clearTimeout(tm);tm=setTimeout(()=>{go();sug()},150)});
</script>
""";
}
