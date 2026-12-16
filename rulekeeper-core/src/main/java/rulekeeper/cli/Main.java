package rulekeeper.cli;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import rulekeeper.report.ReportWriter;
import rulekeeper.sample.BehaviorDiff;
import rulekeeper.sample.BehaviorSampler;
import rulekeeper.sample.ExampleTable;
import rulekeeper.scan.MethodFinding;
import rulekeeper.scan.MoneyScanner;

/**
 * Command-line entry point.
 *
 * <pre>
 * rulekeeper scan   --src &lt;dir&gt; [--out &lt;dir&gt;]
 * rulekeeper sample --src &lt;dir&gt; --classes &lt;dir&gt;[{path separator}&lt;dir&gt;...] --out &lt;dir&gt; [--max-cases 60]
 * rulekeeper diff   --baseline &lt;examples dir&gt; --current &lt;examples dir&gt; [--out &lt;file.md&gt;]
 * </pre>
 *
 * Exit codes: 0 success, 1 behavior changed (diff), 2 usage or input error.
 */
public final class Main {

    public static void main(String[] args) {
        System.exit(run(args));
    }

    static int run(String[] args) {
        if (args.length == 0 || args[0].equals("--help") || args[0].equals("-h")) {
            System.out.println(usage());
            return args.length == 0 ? 2 : 0;
        }
        try {
            Map<String, String> options = parse(args);
            return switch (args[0]) {
                case "scan" -> scan(options);
                case "sample" -> sample(options);
                case "diff" -> diff(options);
                default -> {
                    System.err.println("Unknown command: " + args[0] + "\n\n" + usage());
                    yield 2;
                }
            };
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage() + "\n\n" + usage());
            return 2;
        } catch (Exception e) {
            System.err.println("RuleKeeper failed: " + e);
            return 2;
        }
    }

    private static int scan(Map<String, String> options) throws Exception {
        Path src = required(options, "--src");
        List<MethodFinding> findings = new MoneyScanner().scan(src);
        Path out = Path.of(options.getOrDefault("--out", "rulekeeper-out"));
        ReportWriter.write(out, findings, null);
        long pure = findings.stream().filter(f -> f.category() == MethodFinding.Category.PURE_CALCULATION).count();
        System.out.printf("Found %d money methods (%d pure). Report: %s%n", findings.size(), pure, out.resolve("report.md"));
        return 0;
    }

    private static int sample(Map<String, String> options) throws Exception {
        Path src = required(options, "--src");
        String classes = options.get("--classes");
        if (classes == null) {
            throw new IllegalArgumentException("Missing --classes (the compiled classes folder, e.g. target/classes)");
        }
        Path out = required(options, "--out", false);
        int maxCases = Integer.parseInt(options.getOrDefault("--max-cases", "60"));

        List<MethodFinding> findings = new MoneyScanner().scan(src);
        List<URL> urls = new ArrayList<>();
        for (String entry : classes.split(File.pathSeparator)) {
            urls.add(Path.of(entry).toUri().toURL());
        }
        List<ExampleTable> tables;
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), Main.class.getClassLoader())) {
            tables = new BehaviorSampler(loader, maxCases).sampleAll(findings);
        }
        ReportWriter.write(out, findings, tables);
        long sampled = tables.stream().filter(ExampleTable::sampled).count();
        long rows = tables.stream().mapToLong(t -> t.rows().size()).sum();
        System.out.printf("Found %d money methods; sampled %d with %d recorded examples. Report: %s%n",
                findings.size(), sampled, rows, out.resolve("report.md"));
        return 0;
    }

    private static int diff(Map<String, String> options) throws Exception {
        Path baseline = required(options, "--baseline");
        Path current = required(options, "--current");
        BehaviorDiff.Result result = BehaviorDiff.compare(baseline, current);
        String report = ReportWriter.diffMarkdown(result);
        if (options.containsKey("--out")) {
            Files.writeString(Path.of(options.get("--out")), report, StandardCharsets.UTF_8);
        }
        System.out.print(report);
        return result.hasChanges() ? 1 : 0;
    }

    private static Path required(Map<String, String> options, String name) {
        return required(options, name, true);
    }

    private static Path required(Map<String, String> options, String name, boolean mustExist) {
        String value = options.get(name);
        if (value == null) {
            throw new IllegalArgumentException("Missing " + name);
        }
        Path path = Path.of(value);
        if (mustExist && !Files.exists(path)) {
            throw new IllegalArgumentException("Not found: " + value);
        }
        return path;
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> options = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            if (!args[i].startsWith("--") || i + 1 >= args.length) {
                throw new IllegalArgumentException("Expected --option value pairs, got: " + args[i]);
            }
            options.put(args[i], args[++i]);
        }
        return options;
    }

    private static String usage() {
        return """
                RuleKeeper: find money rules in Java code and record how they behave.

                  rulekeeper scan   --src <dir> [--out <dir>]
                  rulekeeper sample --src <dir> --classes <dir> --out <dir> [--max-cases 60]
                  rulekeeper diff   --baseline <examples dir> --current <examples dir> [--out <file.md>]

                scan    finds money methods and classifies them (pure, side effects, nondeterministic)
                sample  also runs the pure ones on boundary inputs and records example tables
                diff    compares two recorded runs; exits 1 if any recorded behavior changed
                """;
    }

    private Main() {
    }
}
