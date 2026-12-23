package rulekeeper.types;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads the values on one line of RuleKeeper's small, fixed YAML subset: a text, a list or an inline map.
 * Shared by rule files and the types file so that both follow the same rules, without a YAML library.
 */
public final class YamlValues {

    private final Function<String, ? extends RuntimeException> error;

    /** @param error turns a problem into the exception to throw, adding the file name and line */
    public YamlValues(Function<String, ? extends RuntimeException> error) {
        this.error = error;
    }

    /** A quoted string with JSON escapes, or a bare value up to an optional {@code #} comment. */
    public String scalar(String text) {
        String s = text.trim();
        if (s.startsWith("\"")) {
            int[] end = new int[1];
            String value = unquote(s, 0, end);
            if (!stripComment(s.substring(end[0])).isEmpty()) {
                throw error.apply("unexpected text after closing quote");
            }
            return value;
        }
        return stripComment(s);
    }

    /** A list of quoted strings written as {@code ["a", "b"]}. */
    public List<String> flowList(String text) {
        String s = text.trim();
        if (!s.startsWith("[")) {
            throw error.apply("expected a list written as [\"...\", \"...\"]");
        }
        List<String> values = new ArrayList<>();
        int i = skipSpaces(s, 1);
        if (i < s.length() && s.charAt(i) == ']') {
            i++;
        } else {
            while (true) {
                if (i >= s.length() || s.charAt(i) != '"') {
                    throw error.apply("list items must be quoted");
                }
                int[] end = new int[1];
                values.add(unquote(s, i, end));
                i = skipSpaces(s, end[0]);
                if (i < s.length() && s.charAt(i) == ',') {
                    i = skipSpaces(s, i + 1);
                } else if (i < s.length() && s.charAt(i) == ']') {
                    i++;
                    break;
                } else {
                    throw error.apply("expected \",\" or \"]\" in list");
                }
            }
        }
        if (!stripComment(s.substring(i)).isEmpty()) {
            throw error.apply("unexpected text after list");
        }
        return values;
    }

    public Map<String, String> inlineMap(String text) {
        String s = text.trim();
        if (!s.startsWith("{")) {
            throw error.apply("inputs must be written as {name: \"value\", ...}");
        }
        Map<String, String> map = new LinkedHashMap<>();
        int i = 1;
        while (true) {
            i = skipSpaces(s, i);
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                break;
            }
            int colon = s.indexOf(':', i);
            if (colon < 0) {
                throw error.apply("expected \"name: value\" inside {...}");
            }
            String key = s.substring(i, colon).trim();
            i = skipSpaces(s, colon + 1);
            String value;
            if (i < s.length() && s.charAt(i) == '"') {
                int[] end = new int[1];
                value = unquote(s, i, end);
                i = end[0];
            } else {
                int stop = i;
                while (stop < s.length() && s.charAt(stop) != ',' && s.charAt(stop) != '}') {
                    stop++;
                }
                value = s.substring(i, stop).trim();
                i = stop;
            }
            if (key.isEmpty() || map.put(key, value) != null) {
                throw error.apply("input names must be present and unique");
            }
            i = skipSpaces(s, i);
            if (i < s.length() && s.charAt(i) == ',') {
                i++;
            } else if (i >= s.length() || s.charAt(i) != '}') {
                throw error.apply("expected \",\" or \"}\" in inputs");
            }
        }
        if (!stripComment(s.substring(i)).isEmpty()) {
            throw error.apply("unexpected text after inputs");
        }
        return map;
    }

    private String unquote(String s, int start, int[] end) {
        StringBuilder out = new StringBuilder();
        int i = start + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '"') {
                end[0] = i + 1;
                return out.toString();
            }
            if (c == '\\') {
                if (i + 1 >= s.length()) {
                    break;
                }
                char n = s.charAt(++i);
                switch (n) {
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if (i + 4 >= s.length()) {
                            throw error.apply("bad \\u escape");
                        }
                        out.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                        i += 4;
                    }
                    default -> throw error.apply("unknown escape \\" + n);
                }
            } else {
                out.append(c);
            }
            i++;
        }
        throw error.apply("missing closing quote");
    }

    private static int skipSpaces(String s, int i) {
        while (i < s.length() && s.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    /** An inline map whose values are lists: {@code {code: ["EUR", "JPY"], amount: ["1.00"]}}. */
    public Map<String, List<String>> mapOfLists(String text) {
        String s = text.trim();
        if (!s.startsWith("{")) {
            throw error.apply("expected {name: [\"...\", \"...\"], ...}");
        }
        Map<String, List<String>> map = new LinkedHashMap<>();
        int i = skipSpaces(s, 1);
        while (i < s.length() && s.charAt(i) != '}') {
            int colon = s.indexOf(':', i);
            int open = colon < 0 ? -1 : skipSpaces(s, colon + 1);
            if (open < 0 || open >= s.length() || s.charAt(open) != '[') {
                throw error.apply("expected \"name: [...]\" inside {...}");
            }
            String key = s.substring(i, colon).trim();
            int close = endOfList(s, open);
            if (key.isEmpty() || map.put(key, flowList(s.substring(open, close))) != null) {
                throw error.apply("names inside {...} must be present and unique");
            }
            i = skipSpaces(s, close);
            if (i < s.length() && s.charAt(i) == ',') {
                i = skipSpaces(s, i + 1);
            } else if (i >= s.length() || s.charAt(i) != '}') {
                throw error.apply("expected \",\" or \"}\"");
            }
        }
        if (i >= s.length()) {
            throw error.apply("missing closing \"}\"");
        }
        if (!stripComment(s.substring(i + 1)).isEmpty()) {
            throw error.apply("unexpected text after \"}\"");
        }
        return map;
    }

    private int endOfList(String s, int open) {
        int i = open + 1;
        while (i < s.length() && s.charAt(i) != ']') {
            if (s.charAt(i) == '"') {
                int[] end = new int[1];
                unquote(s, i, end);
                i = end[0];
            } else {
                i++;
            }
        }
        if (i >= s.length()) {
            throw error.apply("missing closing \"]\"");
        }
        return i + 1;
    }

    public static String stripComment(String s) {
        int hash = s.indexOf(" #");
        String body = s.startsWith("#") ? "" : hash >= 0 ? s.substring(0, hash) : s;
        return body.trim();
    }
}
