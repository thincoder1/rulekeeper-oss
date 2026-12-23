package rulekeeper.report;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import rulekeeper.sample.BehaviorDiff;
import rulekeeper.sample.ExampleTable;
import rulekeeper.sample.ValueTypes;
import rulekeeper.scan.MethodFinding;

/** Writes scan and sampling results as a readable report, machine-readable JSON, and example files. */
public final class ReportWriter {

    /** Writes {@code findings.json} and {@code report.md}; when tables are given, also {@code examples/}. */
    public static void write(Path out, List<MethodFinding> findings, List<ExampleTable> tables) throws IOException {
        write(out, findings, tables, List.of());
    }

    /** @param types what became of each declared type; empty if the project declares none */
    public static void write(Path out, List<MethodFinding> findings, List<ExampleTable> tables,
                             List<ValueTypes.Status> types) throws IOException {
        Files.createDirectories(out);
        Files.writeString(out.resolve("findings.json"), json(findings), StandardCharsets.UTF_8);
        if (tables != null) {
            Path examples = out.resolve("examples");
            Files.createDirectories(examples);
            for (ExampleTable table : tables) {
                if (table.sampled()) {
                    String base = table.finding().fileSafeId();
                    Files.writeString(examples.resolve(base + ".tsv"), tsv(table), StandardCharsets.UTF_8);
                    Files.writeString(examples.resolve(base + ".yaml"), yaml(table), StandardCharsets.UTF_8);
                }
            }
        }
        Files.writeString(out.resolve("report.md"), markdown(findings, tables, types), StandardCharsets.UTF_8);
    }

    public static String markdown(List<MethodFinding> findings, List<ExampleTable> tables) {
        return markdown(findings, tables, List.of());
    }

    public static String markdown(List<MethodFinding> findings, List<ExampleTable> tables, List<ValueTypes.Status> types) {
        StringBuilder md = new StringBuilder();
        md.append("# RuleKeeper scan report\n\n");
        Map<MethodFinding.Category, Long> byCategory = new TreeMap<>(findings.stream()
                .collect(Collectors.groupingBy(MethodFinding::category, Collectors.counting())));
        long sampled = tables == null ? 0 : tables.stream().filter(ExampleTable::sampled).count();
        md.append("Money methods found: **").append(findings.size()).append("**");
        if (tables != null) {
            md.append(". Sampled with recorded examples: **").append(sampled).append(" of ").append(findings.size()).append("**");
        }
        md.append(".\n\n");
        md.append("| Category | Methods | Meaning |\n| --- | --- | --- |\n");
        md.append("| Pure calculation | ").append(byCategory.getOrDefault(MethodFinding.Category.PURE_CALCULATION, 0L))
                .append(" | Its own class shows only inputs and constants; run only if everything it calls passes the same check |\n");
        md.append("| Side effects | ").append(byCategory.getOrDefault(MethodFinding.Category.SIDE_EFFECTS, 0L))
                .append(" | Touches state, storage, network or console; never run automatically |\n");
        md.append("| Nondeterministic | ").append(byCategory.getOrDefault(MethodFinding.Category.NONDETERMINISTIC, 0L))
                .append(" | Depends on the clock or randomness; results would change between runs |\n\n");

        if (!types.isEmpty()) {
            md.append("Of the sampled methods, **").append(tables.stream().filter(ExampleTable::varied).count())
                    .append("** gave at least two different results that are not errors. The others ran, but their examples say little about a rule.\n\n");
            md.append("## Declared types\n\n| Type | Built with | Used? | Vouched for by |\n| --- | --- | --- | --- |\n");
            for (ValueTypes.Status t : types) {
                md.append("| `").append(t.type().type()).append("` | `").append(t.type().signature()).append("` | ")
                        .append(t.refusal() == null ? "yes" : "no: " + escape(t.refusal())).append(" | ")
                        .append(t.vouchedBy().isEmpty() ? "nobody needed" : escape(t.vouchedBy().stream()
                                .map(v -> v.by() + " on " + v.at() + " for " + v.code() + ": " + v.reason()).collect(Collectors.joining("; "))))
                        .append(" |\n");
            }
            md.append("\nRuleKeeper follows the code that builds and shows each type and refuses it if that code has side effects. "
                    + "Code a person vouched for was not checked by RuleKeeper.\n\n");
        }

        List<MethodFinding> warned = findings.stream().filter(f -> !f.warnings().isEmpty()).toList();
        if (!warned.isEmpty()) {
            md.append("## Warnings\n\n");
            for (MethodFinding f : warned) {
                for (String w : f.warnings()) {
                    md.append("- `").append(f.displayClassName()).append('.').append(f.methodName()).append("` (")
                            .append(f.sourceFile()).append(':').append(f.line()).append("): ").append(w).append('\n');
                }
            }
            md.append('\n');
        }

        md.append("## Methods\n\n| Method | Location | Category | Money signals | Status |\n| --- | --- | --- | --- | --- |\n");
        for (int i = 0; i < findings.size(); i++) {
            MethodFinding f = findings.get(i);
            String status;
            if (tables == null) {
                status = f.category() == MethodFinding.Category.PURE_CALCULATION ? "can be sampled" : String.join("; ", f.reasons());
            } else {
                ExampleTable t = tables.get(i);
                status = t.sampled() ? t.rows().size() + " examples recorded" : t.skipReason()
                        + (f.reasons().isEmpty() ? "" : " (" + String.join("; ", f.reasons()) + ")");
            }
            md.append("| `").append(f.displayClassName()).append('.').append(f.methodName()).append("(")
                    .append(f.params().stream().map(MethodFinding.Param::simpleType).collect(Collectors.joining(", ")))
                    .append(")` | ").append(f.sourceFile()).append(':').append(f.line()).append(" | ")
                    .append(label(f.category())).append(" | ").append(String.join(", ", f.moneySignals()))
                    .append(" | ").append(escape(status)).append(" |\n");
        }

        if (tables != null) {
            for (ExampleTable t : tables) {
                if (!t.sampled()) {
                    continue;
                }
                md.append("\n### `").append(t.finding().displayClassName()).append('.').append(t.finding().methodName())
                        .append("` examples (draft, not yet approved)\n\n");
                t.notes().forEach(n -> md.append("- Note: ").append(escape(n)).append('\n'));
                if (!t.notes().isEmpty()) {
                    md.append('\n');
                }
                boolean amounts = !t.amounts().isEmpty();
                md.append('|');
                t.headers().forEach(h -> md.append(' ').append(h).append(" |"));
                md.append(amounts ? " " + BehaviorDiff.AMOUNT + " |\n|" : "\n|");
                t.headers().forEach(h -> md.append(" --- |"));
                md.append(amounts ? " --- |\n" : "\n");
                for (int r = 0; r < t.rows().size(); r++) {
                    md.append('|');
                    t.rows().get(r).forEach(cell -> md.append(' ').append(escape(cell)).append(" |"));
                    md.append(amounts ? " " + escape(t.amounts().get(r)) + " |\n" : "\n");
                }
            }
        }
        return md.toString();
    }

    /** Before/after comparison as Markdown. */
    public static String diffMarkdown(BehaviorDiff.Result result) {
        StringBuilder md = new StringBuilder("# Behavior changes\n\n");
        if (!result.hasChanges()) {
            md.append("No recorded behavior changed across ").append(result.methodsCompared()).append(" methods.\n");
            return md.toString();
        }
        md.append("**").append(result.changes().size()).append(" recorded examples changed** across ")
                .append(result.methodsCompared()).append(" compared methods. Each change needs an approved rule update, or it is a bug.\n\n");
        if (!result.changes().isEmpty()) {
            md.append("| Method | Inputs | Before | After |\n| --- | --- | --- | --- |\n");
            for (BehaviorDiff.Change c : result.changes()) {
                md.append("| `").append(c.methodId()).append("` | ").append(escape(c.inputs())).append(" | ")
                        .append(escape(c.before())).append(" | ").append(escape(c.after())).append(" |\n");
            }
        }
        if (!result.missingInCurrent().isEmpty()) {
            md.append("\nNo longer sampled (removed, renamed, or now has side effects):\n\n");
            result.missingInCurrent().forEach(id -> md.append("- `").append(id).append("`\n"));
        }
        return md.toString();
    }

    static String tsv(ExampleTable table) {
        StringBuilder out = new StringBuilder("# ").append(table.finding().id()).append('\n');
        boolean amounts = !table.amounts().isEmpty();
        out.append(String.join("\t", table.headers())).append(amounts ? "\t" + BehaviorDiff.AMOUNT + "\n" : "\n");
        for (int r = 0; r < table.rows().size(); r++) {
            out.append(table.rows().get(r).stream().map(ReportWriter::cell).collect(Collectors.joining("\t")))
                    .append(amounts ? "\t" + cell(table.amounts().get(r)) + "\n" : "\n");
        }
        return out.toString();
    }

    static String yaml(ExampleTable table) {
        MethodFinding f = table.finding();
        StringBuilder y = new StringBuilder();
        y.append("# Draft examples recorded by running the code on boundary inputs.\n");
        y.append("# A person must approve, reject (bug) or mark these unknown before they become a rule.\n");
        y.append("rule:\n");
        y.append("  id: ").append(quote(f.id())).append('\n');
        y.append("  status: draft   # draft | approved | bug | unknown\n");
        y.append("  source: ").append(quote(f.sourceFile() + ":" + f.line())).append('\n');
        y.append("  signals: [").append(f.moneySignals().stream().map(ReportWriter::quote).collect(Collectors.joining(", "))).append("]\n");
        y.append("examples:\n");
        int params = table.headers().size() - 1;
        for (int r = 0; r < table.rows().size(); r++) {
            List<String> row = table.rows().get(r);
            y.append("  - inputs: {");
            for (int i = 0; i < params; i++) {
                if (i > 0) {
                    y.append(", ");
                }
                y.append(table.headers().get(i)).append(": ").append(quote(row.get(i)));
            }
            y.append("}\n    result: ").append(quote(row.get(params))).append('\n');
            if (!table.amounts().isEmpty() && !table.amounts().get(r).isEmpty()) {
                y.append("    amount: ").append(quote(table.amounts().get(r))).append('\n');
            }
        }
        return y.toString();
    }

    static String json(List<MethodFinding> findings) {
        StringBuilder j = new StringBuilder("[\n");
        for (int i = 0; i < findings.size(); i++) {
            MethodFinding f = findings.get(i);
            j.append("  {\"id\": ").append(quote(f.id()))
                    .append(", \"file\": ").append(quote(f.sourceFile()))
                    .append(", \"line\": ").append(f.line())
                    .append(", \"category\": ").append(quote(f.category().name()))
                    .append(", \"static\": ").append(f.isStatic())
                    .append(", \"returnType\": ").append(quote(f.returnType()))
                    .append(", \"params\": [").append(f.params().stream()
                            .map(p -> "{\"type\": " + quote(p.type()) + ", \"name\": " + quote(p.name()) + "}")
                            .collect(Collectors.joining(", "))).append(']')
                    .append(", \"signals\": ").append(array(f.moneySignals()))
                    .append(", \"reasons\": ").append(array(f.reasons()))
                    .append(", \"warnings\": ").append(array(f.warnings()))
                    .append(", \"decimalLiterals\": ").append(array(f.decimalLiterals()))
                    .append('}').append(i < findings.size() - 1 ? ",\n" : "\n");
        }
        return j.append("]\n").toString();
    }

    private static String array(List<String> values) {
        return "[" + values.stream().map(ReportWriter::quote).collect(Collectors.joining(", ")) + "]";
    }

    /** JSON-style quoting; also valid YAML double-quoted strings. */
    static String quote(String value) {
        StringBuilder q = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> q.append("\\\"");
                case '\\' -> q.append("\\\\");
                case '\n' -> q.append("\\n");
                case '\r' -> q.append("\\r");
                case '\t' -> q.append("\\t");
                default -> {
                    if (c < 0x20) {
                        q.append(String.format("\\u%04x", (int) c));
                    } else {
                        q.append(c);
                    }
                }
            }
        }
        return q.append('"').toString();
    }

    private static String cell(String value) {
        return value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private static String escape(String value) {
        return value.replace("|", "\\|").replace('\n', ' ');
    }

    private static String label(MethodFinding.Category category) {
        return switch (category) {
            case PURE_CALCULATION -> "Pure calculation";
            case SIDE_EFFECTS -> "Side effects";
            case NONDETERMINISTIC -> "Nondeterministic";
        };
    }

    private ReportWriter() {
    }
}
