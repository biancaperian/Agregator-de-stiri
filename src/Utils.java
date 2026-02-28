import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

public class Utils {

    // Rezolvă calea fișierului, căutând și în fallback-uri (checker/input/files)
    public static Path resolvePathRobust(Path baseDir, String relativePath) {
        Path p = baseDir.resolve(relativePath).normalize();
        return p;
    }

    // Citește liniile dintr-un fișier, opțional sărind peste prima linie dacă e număr
    public static List<String> readListFile(Path p, boolean skipHeaderCount) {
        if (!Files.exists(p)) return Collections.emptyList();
        try {
            List<String> lines = Files.readAllLines(p).stream()
                    .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toList());

            if (skipHeaderCount && !lines.isEmpty()) {
                try {
                    Integer.parseInt(lines.get(0));
                    return lines.subList(1, lines.size());
                } catch (NumberFormatException e) {
                    return lines;
                }
            }
            return lines;
        } catch (IOException e) { return Collections.emptyList(); }
    }

    // Scrie o listă de string-uri într-un fișier, sortată alfabetic
    public static void writeSortedFile(String filename, List<String> lines) {
        Collections.sort(lines);
        try {
            Files.write(Paths.get(filename), lines);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    // Scrie un map (Nume -> Lista UUIDs) în fișiere separate
    public static void writeMapToFiles(Map<String, List<String>> map) {
        map.forEach((name, uuids) -> writeSortedFile(name + ".txt", uuids));
    }

    // Normalizează numele categoriei (fără virgule, spații -> underscore)
    public static String normalizeCategoryName(String cat) {
        return cat.replace(",", "").trim().replaceAll("\\s+", "_");
    }

    // Găsește cheia cu cele mai multe valori (pentru reports.txt)
    public static String getTopKey(Map<String, List<String>> map) {
        String top = "";
        int max = -1;
        for (Map.Entry<String, List<String>> e : map.entrySet()) {
            int sz = e.getValue().size();
            if (sz > max || (sz == max && (top.isEmpty() || e.getKey().compareTo(top) < 0))) {
                max = sz;
                top = e.getKey();
            }
        }
        return top;
    }
}