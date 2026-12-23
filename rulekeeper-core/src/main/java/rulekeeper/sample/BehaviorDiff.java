package rulekeeper.sample;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Compares two sets of recorded examples (before and after a change) and lists every input
 * whose result changed. This is the "before and after" view an approver sees: computed by
 * running both versions, never written by AI.
 */
public final class BehaviorDiff {

    /** One input whose result differs between the two runs. */
    public record Change(String methodId, String inputs, String before, String after) {
    }

    /** Result of a comparison. */
    public record Result(List<Change> changes, List<String> missingInCurrent, List<String> newInCurrent, int methodsCompared) {

        public boolean hasChanges() {
            return !changes.isEmpty() || !missingInCurrent.isEmpty();
        }
    }

    public static Result compare(Path baselineExamples, Path currentExamples) throws IOException {
        Map<String, Path> before = tsvFiles(baselineExamples);
        Map<String, Path> after = tsvFiles(currentExamples);
        List<Change> changes = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> added = new ArrayList<>();
        int compared = 0;
        for (String id : new TreeSet<>(before.keySet())) {
            if (!after.containsKey(id)) {
                missing.add(id);
                continue;
            }
            compared++;
            String displayId = displayId(before.get(id), id);
            Map<String, String> oldRows = rows(before.get(id));
            Map<String, String> newRows = rows(after.get(id));
            for (Map.Entry<String, String> entry : oldRows.entrySet()) {
                String newResult = newRows.get(entry.getKey());
                if (newResult != null && !newResult.equals(entry.getValue())) {
                    changes.add(new Change(displayId, entry.getKey(), entry.getValue(), newResult));
                }
            }
            // a result can look the same while its amount changed, for example if the text leaves out decimals
            Map<String, String> oldAmounts = rows(before.get(id), AMOUNT);
            Map<String, String> newAmounts = rows(after.get(id), AMOUNT);
            for (Map.Entry<String, String> entry : oldAmounts.entrySet()) {
                String newAmount = newAmounts.get(entry.getKey());
                if (newAmount != null && !newAmount.equals(entry.getValue())
                        && oldRows.get(entry.getKey()).equals(newRows.get(entry.getKey()))) {
                    changes.add(new Change(displayId, entry.getKey(), oldRows.get(entry.getKey()) + " (amount " + entry.getValue() + ")",
                            newRows.get(entry.getKey()) + " (amount " + newAmount + ")"));
                }
            }
        }
        for (String id : new TreeSet<>(after.keySet())) {
            if (!before.containsKey(id)) {
                added.add(id);
            }
        }
        return new Result(changes, missing, added, compared);
    }

    private static Map<String, Path> tsvFiles(Path dir) throws IOException {
        Map<String, Path> files = new LinkedHashMap<>();
        if (!Files.isDirectory(dir)) {
            throw new IOException("Not a folder of examples: " + dir);
        }
        try (Stream<Path> list = Files.list(dir)) {
            list.filter(p -> p.toString().endsWith(".tsv")).sorted().forEach(p -> {
                String name = p.getFileName().toString();
                files.put(name.substring(0, name.length() - 4), p);
            });
        }
        return files;
    }

    /** The method id written on the file's "# " comment line, or the file name if there is none. */
    private static String displayId(Path tsv, String fallback) throws IOException {
        List<String> lines = Files.readAllLines(tsv, StandardCharsets.UTF_8);
        return !lines.isEmpty() && lines.get(0).startsWith("# ") ? lines.get(0).substring(2).trim() : fallback;
    }

    /** Header of the extra column that holds the amount of a result of a declared type. */
    public static final String AMOUNT = "amount of result";

    private static Map<String, String> rows(Path tsv) throws IOException {
        return rows(tsv, "result");
    }

    /** Maps "param=value, ..." to the named column, or nothing if the file has no such column. Comment lines start with "#"; the next line holds the headers. */
    private static Map<String, String> rows(Path tsv, String column) throws IOException {
        List<String> lines = Files.readAllLines(tsv, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.startsWith("#")).toList();
        Map<String, String> rows = new LinkedHashMap<>();
        if (lines.isEmpty()) {
            return rows;
        }
        List<String> headers = List.of(lines.get(0).split("\t", -1));
        int inputs = headers.lastIndexOf("result");
        int wanted = headers.lastIndexOf(column);
        if (inputs < 0 || wanted < 0) {
            return rows;
        }
        for (int i = 1; i < lines.size(); i++) {
            String[] cells = lines.get(i).split("\t", -1);
            StringBuilder key = new StringBuilder();
            for (int c = 0; c < inputs && c < cells.length; c++) {
                if (c > 0) {
                    key.append(", ");
                }
                key.append(headers.get(c)).append('=').append(cells[c]);
            }
            if (wanted < cells.length) {
                rows.put(key.toString(), cells[wanted]);
            }
        }
        return rows;
    }

    private BehaviorDiff() {
    }
}
