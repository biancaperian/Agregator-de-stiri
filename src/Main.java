import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import com.fasterxml.jackson.databind.*;

class Tema1 {

    // Container pentru rezultate parțiale (per thread)
    static class PartialResult {
        Map<String, List<String>> catToUuids = new HashMap<>();
        Map<String, List<String>> langToUuids = new HashMap<>();
        Map<String, Integer> wordCounts = new HashMap<>();
        Map<String, Integer> authorCounts = new HashMap<>();
    }

    // Date statice globale (read-only după inițializare)
    static Set<String> CATEGORIES_SET;
    static Set<String> LANGUAGES_SET;
    static Set<String> LINKING_WORDS;

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            System.err.println("Usage: java Tema1 <threads> <articles_list> <inputs>");
            System.exit(1);
        }

        // --- 1. CONFIGURARE ---
        int numThreads = Integer.parseInt(args[0]);
        Path articlesListPath = Paths.get(args[1]);
        Path inputsPath = Paths.get(args[2]);

        if (!Files.exists(articlesListPath) || !Files.exists(inputsPath)) {
            System.exit(3);
        }

        // Citire inputs.txt
        List<String> inputsLines = Utils.readListFile(inputsPath, false);
        if (!inputsLines.isEmpty()) {
            try { Integer.parseInt(inputsLines.get(0)); inputsLines = inputsLines.subList(1, inputsLines.size()); }
            catch (NumberFormatException e) {}
        }
        if (inputsLines.size() < 3) System.exit(5);

        Path inputsDir = inputsPath.getParent() != null ? inputsPath.getParent() : Paths.get(".");

        // Încărcare date auxiliare
        LANGUAGES_SET = new HashSet<>(Utils.readListFile(Utils.resolvePathRobust(inputsDir, inputsLines.get(0)), true));
        CATEGORIES_SET = new HashSet<>(Utils.readListFile(Utils.resolvePathRobust(inputsDir, inputsLines.get(1)), true));
        List<String> rawLinking = Utils.readListFile(Utils.resolvePathRobust(inputsDir, inputsLines.get(2)), true);
        LINKING_WORDS = rawLinking.stream().map(w -> w.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());

        // Încărcare listă fișiere articole
        List<String> articleFilesRaw = Utils.readListFile(articlesListPath, true);
        Path artBaseDir = articlesListPath.getParent() != null ? articlesListPath.getParent() : Paths.get(".");
        List<Path> articlePaths = articleFilesRaw.stream()
                .map(s -> artBaseDir.resolve(s).normalize())
                .collect(Collectors.toList());

        // --- 2. EXECUȚIE PARALELĂ CU COMPLETABLEFUTURE ---

        // Creăm pool-ul o singură dată
        ExecutorService pool = Executors.newFixedThreadPool(numThreads);

        // A. Parsare
        List<Article> allRawArticles = parseFilesAsync(pool, articlePaths);

        // B. Filtrare Duplicate
        List<Article> uniqueArticles = filterDuplicatesAsync(pool, allRawArticles, numThreads);
        int duplicatesCount = allRawArticles.size() - uniqueArticles.size();

        // C. Procesare Map-Reduce
        PartialResult finalResult = processArticlesAsync(pool, uniqueArticles, numThreads);

        pool.shutdown();

        // --- 3. GENERARE OUTPUT ---

        Utils.writeMapToFiles(finalResult.catToUuids);
        Utils.writeMapToFiles(finalResult.langToUuids);

        writeAllArticles(uniqueArticles);
        writeKeywords(finalResult.wordCounts);
        writeReports(uniqueArticles, finalResult, duplicatesCount);
    }

    // --------------------------------------------------------
    // LOGICĂ DE PARALELIZARE (CompletableFuture)
    // --------------------------------------------------------

    private static List<Article> parseFilesAsync(ExecutorService pool, List<Path> paths) {
        ObjectMapper mapper = new ObjectMapper();

        // Lansăm toate task-urile asincron
        List<CompletableFuture<List<Article>>> futures = paths.stream()
                .map(p -> CompletableFuture.supplyAsync(() -> parseFile(p, mapper), pool))
                .collect(Collectors.toList());

        // Așteptăm să se termine toate (Join)
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        // Colectăm rezultatele
        return futures.stream()
                .map(CompletableFuture::join) // join() aici este safe pentru că am așteptat deja cu allOf
                .flatMap(List::stream)
                .collect(Collectors.toList());
    }

    private static List<Article> filterDuplicatesAsync(ExecutorService pool, List<Article> articles, int threads) {
        ConcurrentHashMap<String, AtomicInteger> uuidCounts = new ConcurrentHashMap<>();
        ConcurrentHashMap<String, AtomicInteger> titleCounts = new ConcurrentHashMap<>();

        int chunkSize = Math.max(1, (articles.size() + threads - 1) / threads);
        List<CompletableFuture<Void>> tasks = new ArrayList<>();

        // Map Phase: Count Async
        for (int i = 0; i < articles.size(); i += chunkSize) {
            List<Article> sub = articles.subList(i, Math.min(i + chunkSize, articles.size()));

            tasks.add(CompletableFuture.runAsync(() -> {
                for (Article a : sub) {
                    uuidCounts.computeIfAbsent(a.uuid, k -> new AtomicInteger(0)).incrementAndGet();
                    titleCounts.computeIfAbsent(a.title, k -> new AtomicInteger(0)).incrementAndGet();
                }
            }, pool));
        }

        // Wait for counting to finish
        CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();

        // Filter Phase (Sequential is fine here for stability)
        List<Article> unique = new ArrayList<>(articles.size());
        for (Article a : articles) {
            if (uuidCounts.get(a.uuid).get() == 1 && titleCounts.get(a.title).get() == 1) {
                unique.add(a);
            }
        }
        return unique;
    }

    private static PartialResult processArticlesAsync(ExecutorService pool, List<Article> articles, int threads) {
        int chunkSize = Math.max(1, (articles.size() + threads - 1) / threads);
        List<CompletableFuture<PartialResult>> tasks = new ArrayList<>();

        // Launch Processing Tasks
        for (int i = 0; i < articles.size(); i += chunkSize) {
            List<Article> sub = articles.subList(i, Math.min(i + chunkSize, articles.size()));
            tasks.add(CompletableFuture.supplyAsync(() -> processChunk(sub), pool));
        }

        // Wait for all
        CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();

        // Reduce (Merge) Results
        PartialResult finalRes = new PartialResult();
        for (CompletableFuture<PartialResult> f : tasks) {
            PartialResult pr = f.join();
            pr.catToUuids.forEach((k, v) -> finalRes.catToUuids.computeIfAbsent(k, x -> new ArrayList<>()).addAll(v));
            pr.langToUuids.forEach((k, v) -> finalRes.langToUuids.computeIfAbsent(k, x -> new ArrayList<>()).addAll(v));
            pr.wordCounts.forEach((k, v) -> finalRes.wordCounts.merge(k, v, Integer::sum));
            pr.authorCounts.forEach((k, v) -> finalRes.authorCounts.merge(k, v, Integer::sum));
        }
        return finalRes;
    }

    // --------------------------------------------------------
    // LOGICĂ WORKER (Neschimbată)
    // --------------------------------------------------------

    private static PartialResult processChunk(List<Article> articles) {
        PartialResult res = new PartialResult();
        for (Article a : articles) {
            res.authorCounts.merge(a.author, 1, Integer::sum);

            Set<String> processedCats = new HashSet<>();
            for (String c : a.categories) {
                if (CATEGORIES_SET.contains(c)) {
                    String norm = Utils.normalizeCategoryName(c);
                    if (processedCats.add(norm)) {
                        res.catToUuids.computeIfAbsent(norm, k -> new ArrayList<>()).add(a.uuid);
                    }
                }
            }

            if (LANGUAGES_SET.contains(a.language)) {
                res.langToUuids.computeIfAbsent(a.language, k -> new ArrayList<>()).add(a.uuid);
            }

            if ("english".equals(a.language) && a.text != null && !a.text.isEmpty()) {
                Set<String> uniqueWords = new HashSet<>();
                String lower = a.text.toLowerCase(Locale.ROOT);
                String[] tokens = lower.split("\\s+");
                for (String t : tokens) {
                    StringBuilder sb = new StringBuilder();
                    for (char c : t.toCharArray()) if (c >= 'a' && c <= 'z') sb.append(c);
                    String w = sb.toString();
                    if (!w.isEmpty() && !LINKING_WORDS.contains(w)) uniqueWords.add(w);
                }
                for (String w : uniqueWords) res.wordCounts.merge(w, 1, Integer::sum);
            }
        }
        return res;
    }

    private static List<Article> parseFile(Path p, ObjectMapper mapper) {
        List<Article> list = new ArrayList<>();
        if (!Files.exists(p)) return list;
        try (InputStream is = Files.newInputStream(p)) {
            JsonNode root = mapper.readTree(is);
            if (root == null) return list;
            if (root.isArray()) for (JsonNode n : root) addIfValid(list, n);
            else if (root.isObject()) addIfValid(list, root);
        } catch (IOException e) {}
        return list;
    }

    private static void addIfValid(List<Article> list, JsonNode n) {
        Article a = new Article();
        a.uuid = txt(n, "uuid"); a.title = txt(n, "title"); a.published = txt(n, "published");
        a.author = n.has("author") ? n.get("author").asText("") : "";
        a.url = n.has("url") ? n.get("url").asText("") : "";
        a.text = n.has("text") ? n.get("text").asText("") : "";
        a.language = n.has("language") ? n.get("language").asText("") : "";
        if (n.has("categories") && n.get("categories").isArray()) {
            for (JsonNode c : n.get("categories")) a.categories.add(c.asText());
        }
        if (a.uuid != null && a.title != null && a.published != null) list.add(a);
    }

    private static String txt(JsonNode n, String f) {
        return n.has(f) && !n.get(f).isNull() ? n.get(f).asText() : null;
    }

    // --------------------------------------------------------
    // SCRIERE OUTPUT
    // --------------------------------------------------------

    private static void writeAllArticles(List<Article> articles) throws IOException {
        articles.sort((a1, a2) -> {
            int cmp = a2.published.compareTo(a1.published);
            return cmp != 0 ? cmp : a1.uuid.compareTo(a2.uuid);
        });
        try (BufferedWriter bw = Files.newBufferedWriter(Paths.get("all_articles.txt"))) {
            for (Article a : articles) { bw.write(a.uuid + " " + a.published); bw.newLine(); }
        }
    }

    private static void writeKeywords(Map<String, Integer> counts) throws IOException {
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((e1, e2) -> {
            int c = e2.getValue().compareTo(e1.getValue());
            return c != 0 ? c : e1.getKey().compareTo(e2.getKey());
        });
        try (BufferedWriter bw = Files.newBufferedWriter(Paths.get("keywords_count.txt"))) {
            for (var e : sorted) { bw.write(e.getKey() + " " + e.getValue()); bw.newLine(); }
        }
    }

    private static void writeReports(List<Article> articles, PartialResult res, int duplicates) throws IOException {
        String bestAuth = ""; int maxAuth = -1;
        for (var e : res.authorCounts.entrySet()) {
            if (e.getValue() > maxAuth || (e.getValue() == maxAuth && (bestAuth.isEmpty() || e.getKey().compareTo(bestAuth) < 0))) {
                maxAuth = e.getValue(); bestAuth = e.getKey();
            }
        }

        String topLang = Utils.getTopKey(res.langToUuids);
        String topCat = Utils.getTopKey(res.catToUuids);
        String topKw = ""; int maxKw = 0;
        for (var e : res.wordCounts.entrySet()) {
            if (e.getValue() > maxKw || (e.getValue() == maxKw && (topKw.isEmpty() || e.getKey().compareTo(topKw) < 0))) {
                maxKw = e.getValue(); topKw = e.getKey();
            }
        }

        String recDate = "", recUrl = "";
        if (!articles.isEmpty()) { recDate = articles.get(0).published; recUrl = articles.get(0).url; }

        List<String> lines = Arrays.asList(
                "duplicates_found - " + duplicates,
                "unique_articles - " + articles.size(),
                "best_author - " + bestAuth + " " + maxAuth,
                "top_language - " + topLang + " " + (topLang.isEmpty() ? 0 : res.langToUuids.get(topLang).size()),
                "top_category - " + topCat + " " + (topCat.isEmpty() ? 0 : res.catToUuids.get(topCat).size()),
                "most_recent_article - " + recDate + " " + recUrl,
                "top_keyword_en - " + topKw + " " + maxKw
        );
        Files.write(Paths.get("reports.txt"), lines);
    }
}