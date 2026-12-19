package rulekeeper.mutation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The lines a change touches, read from a unified diff ({@code git diff -U0 <base>}). Only the new
 * side of the diff counts; a hunk that only deletes lines touches the line where they were.
 */
public final class ChangedLines {

    private static final Pattern HUNK = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,(\\d+))? @@");

    /** file path as written in the diff -> touched [from, to] ranges */
    private final Map<String, List<int[]>> ranges;

    private ChangedLines(Map<String, List<int[]>> ranges) {
        this.ranges = ranges;
    }

    public static ChangedLines parse(String diff) {
        Map<String, List<int[]>> ranges = new TreeMap<>();
        String file = null;
        for (String line : diff.split("\n")) {
            if (line.startsWith("+++ ")) {
                String path = line.substring(4).strip();
                file = path.equals("/dev/null") ? null : path.startsWith("b/") ? path.substring(2) : path;
                continue;
            }
            Matcher m = HUNK.matcher(line);
            if (file != null && m.find()) {
                int start = Integer.parseInt(m.group(1));
                int count = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
                int to = count == 0 ? start : start + count - 1;
                ranges.computeIfAbsent(file, f -> new ArrayList<>()).add(new int[] {Math.max(start, 1), Math.max(to, 1)});
            }
        }
        return new ChangedLines(ranges);
    }

    /** Whether the change touches any line from {@code from} to {@code to} of {@code sourceFile} (relative to a source root). */
    public boolean touches(String sourceFile, int from, int to) {
        for (Map.Entry<String, List<int[]>> e : ranges.entrySet()) {
            if (e.getKey().equals(sourceFile) || e.getKey().endsWith("/" + sourceFile)) {
                for (int[] r : e.getValue()) {
                    if (r[0] <= to && r[1] >= from) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public boolean isEmpty() {
        return ranges.isEmpty();
    }
}
