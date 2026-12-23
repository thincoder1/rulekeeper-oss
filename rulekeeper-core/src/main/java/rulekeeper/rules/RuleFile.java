package rulekeeper.rules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import rulekeeper.types.YamlValues;

/**
 * Reads and writes rule files.
 *
 * <p>The format is a small, fixed subset of YAML so that rule files stay readable for analysts and
 * auditors and can be parsed without a third-party library. Unknown keys are rejected rather than
 * ignored, so a typo can never silently drop part of a rule.
 */
public final class RuleFile {

    /** File name for a rule, for example {@code minibank.money.FeeCalculator.wireTransferFee_BigDecimal_.yaml}. */
    public static String fileName(String ruleId) {
        return ruleId.replaceAll("[^A-Za-z0-9._-]", "_") + ".yaml";
    }

    public static void write(Path file, Rule rule) throws IOException {
        Files.writeString(file, format(rule), StandardCharsets.UTF_8);
    }

    public static Rule read(Path file) throws IOException {
        return parse(Files.readString(file, StandardCharsets.UTF_8), file.getFileName().toString());
    }

    /** Reads every {@code *.yaml} rule in a folder, sorted by file name. */
    public static Map<Path, Rule> readAll(Path dir) throws IOException {
        Map<Path, Rule> rules = new LinkedHashMap<>();
        if (!Files.isDirectory(dir)) {
            return rules;
        }
        List<Path> files;
        try (Stream<Path> list = Files.list(dir)) {
            files = list.filter(p -> p.getFileName().toString().endsWith(".yaml")).sorted().toList();
        }
        for (Path file : files) {
            rules.put(file, read(file));
        }
        return rules;
    }

    public static String format(Rule rule) {
        StringBuilder y = new StringBuilder();
        y.append("""
                # RuleKeeper rule for one money method.
                # The examples were recorded by running the code on boundary inputs. They are not written by AI.
                #
                # To decide, set status and fill in decision:
                #   approved  the examples are correct; any change to them fails the generated check
                #   unknown   not sure; current behavior stays locked until someone decides
                #   bug       the examples show wrong behavior; stays locked until a different person fills in second-approver
                """);
        y.append("id: ").append(quote(rule.id())).append('\n');
        y.append("source: ").append(quote(rule.source())).append('\n');
        y.append("status: ").append(rule.status().yaml()).append("   # draft | approved | unknown | bug\n");
        y.append("sentence: ").append(quote(rule.sentence())).append("   # the rule in plain English\n");
        Rule.Decision d = rule.decision();
        y.append("decision:\n");
        y.append("  by: ").append(quote(d.by())).append('\n');
        y.append("  at: ").append(quote(d.at())).append("   # date, for example 2026-12-16\n");
        y.append("  reason: ").append(quote(d.reason())).append('\n');
        y.append("  second-approver: ").append(quote(d.secondApprover())).append("   # for bug: a different person who confirms the claim\n");
        y.append("  second-approved-at: ").append(quote(d.secondApprovedAt())).append("   # date of that confirmation\n");
        Rule.Proposal pr = rule.proposal();
        y.append("proposal:   # filled in by the AI rule proposer: a guess with sources, never a decision\n");
        y.append("  by: ").append(quote(pr.by())).append('\n');
        y.append("  at: ").append(quote(pr.at())).append('\n');
        y.append("  sources: ").append(list(pr.sources())).append('\n');
        y.append("  rejected: ").append(list(pr.rejected())).append("   # proposed properties that failed validation\n");
        Rule.Properties p = rule.properties();
        y.append("properties:   # optional; each one is checked against every example\n");
        y.append("  rounding: ").append(quote(p.rounding())).append("   # for example HALF_UP; must match the source\n");
        y.append("  scale: ").append(p.scale() == null ? "\"\"" : p.scale().toString())
                .append("   # every numeric result has exactly this many decimal places\n");
        y.append("  minimum: ").append(quote(p.minimum())).append('\n');
        y.append("  maximum: ").append(quote(p.maximum())).append('\n');
        y.append("  never-negative: ").append(p.neverNegative()).append('\n');
        y.append("  never-decreases-in: ").append(quote(p.neverDecreasesIn()))
                .append("   # an input name: raising only that input never lowers the result\n");
        y.append("examples:\n");
        for (Rule.Example e : rule.examples()) {
            y.append("  - inputs: {");
            boolean first = true;
            for (Map.Entry<String, String> in : e.inputs().entrySet()) {
                if (!first) {
                    y.append(", ");
                }
                first = false;
                y.append(in.getKey()).append(": ").append(quote(in.getValue()));
            }
            y.append("}\n    result: ").append(quote(e.result())).append('\n');
            if (!e.amount().isEmpty()) {
                y.append("    amount: ").append(quote(e.amount())).append('\n');
            }
        }
        return y.toString();
    }

    public static Rule parse(String text, String name) {
        Parser p = new Parser(text, name);
        return p.parse();
    }

    /** A rule file that does not follow the fixed format. */
    public static final class FormatException extends IllegalArgumentException {

        FormatException(String message) {
            super(message);
        }
    }

    private static final class Parser {

        private final String[] lines;
        private final String name;
        private int lineNo;
        private final YamlValues yaml = new YamlValues(this::error);

        Parser(String text, String name) {
            this.lines = text.split("\r?\n", -1);
            this.name = name;
        }

        Rule parse() {
            Map<String, String> top = new LinkedHashMap<>();
            Map<String, String> decision = new LinkedHashMap<>();
            Map<String, String> properties = new LinkedHashMap<>();
            Map<String, String> proposal = new LinkedHashMap<>();
            Map<String, List<String>> proposalLists = new LinkedHashMap<>();
            List<Rule.Example> examples = new ArrayList<>();
            String section = null;
            Map<String, String> pendingInputs = null;
            for (lineNo = 1; lineNo <= lines.length; lineNo++) {
                String raw = lines[lineNo - 1];
                String trimmed = raw.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                int indent = raw.length() - raw.stripLeading().length();
                if (indent == 0) {
                    if (pendingInputs != null) {
                        throw error("example has inputs but no result");
                    }
                    int colon = trimmed.indexOf(':');
                    if (colon < 0) {
                        throw error("expected \"key: value\"");
                    }
                    String key = trimmed.substring(0, colon).trim();
                    String rest = trimmed.substring(colon + 1);
                    switch (key) {
                        case "id", "source", "status", "sentence" -> {
                            section = null;
                            putOnce(top, key, yaml.scalar(rest));
                        }
                        case "decision", "proposal", "properties", "examples" -> {
                            if (!YamlValues.stripComment(rest).isEmpty()) {
                                throw error(key + " must be followed by indented lines");
                            }
                            section = key;
                        }
                        default -> throw error("unknown key \"" + key + "\"");
                    }
                    continue;
                }
                if (section == null) {
                    throw error("unexpected indented line");
                }
                switch (section) {
                    case "decision" -> keyValue(trimmed, decision, List.of("by", "at", "reason", "second-approver", "second-approved-at"));
                    case "proposal" -> {
                        int colon = trimmed.indexOf(':');
                        String key = colon < 0 ? "" : trimmed.substring(0, colon).trim();
                        if (key.equals("sources") || key.equals("rejected")) {
                            if (proposalLists.put(key, yaml.flowList(trimmed.substring(colon + 1))) != null) {
                                throw error("\"" + key + "\" appears twice");
                            }
                        } else {
                            keyValue(trimmed, proposal, List.of("by", "at", "sources", "rejected"));
                        }
                    }
                    case "properties" -> keyValue(trimmed, properties,
                            List.of("rounding", "scale", "minimum", "maximum", "never-negative", "never-decreases-in"));
                    case "examples" -> {
                        if (trimmed.startsWith("- inputs:")) {
                            if (pendingInputs != null) {
                                throw error("example has inputs but no result");
                            }
                            pendingInputs = yaml.inlineMap(trimmed.substring("- inputs:".length()));
                        } else if (trimmed.startsWith("result:")) {
                            if (pendingInputs == null) {
                                throw error("result without inputs");
                            }
                            examples.add(new Rule.Example(pendingInputs, yaml.scalar(trimmed.substring("result:".length()))));
                            pendingInputs = null;
                        } else if (trimmed.startsWith("amount:")) {
                            Rule.Example last = examples.isEmpty() || pendingInputs != null ? null : examples.remove(examples.size() - 1);
                            if (last == null || !last.amount().isEmpty()) {
                                throw error("amount must follow the result it belongs to");
                            }
                            examples.add(new Rule.Example(last.inputs(), last.result(), yaml.scalar(trimmed.substring("amount:".length()))));
                        } else {
                            throw error("expected \"- inputs: {...}\", \"result: ...\" or \"amount: ...\"");
                        }
                    }
                    default -> throw error("unexpected line");
                }
            }
            if (pendingInputs != null) {
                throw new FormatException(name + ": last example has inputs but no result");
            }
            for (String required : List.of("id", "source", "status")) {
                if (!top.containsKey(required) || top.get(required).isEmpty()) {
                    throw new FormatException(name + ": missing " + required);
                }
            }
            Rule.Status status;
            try {
                status = Rule.Status.parse(top.get("status"));
            } catch (IllegalArgumentException e) {
                throw new FormatException(name + ": " + e.getMessage());
            }
            Rule.Decision d = new Rule.Decision(decision.getOrDefault("by", ""), decision.getOrDefault("at", ""),
                    decision.getOrDefault("reason", ""), decision.getOrDefault("second-approver", ""),
                    decision.getOrDefault("second-approved-at", ""));
            Integer scale = null;
            String scaleText = properties.getOrDefault("scale", "");
            if (!scaleText.isEmpty()) {
                try {
                    scale = Integer.parseInt(scaleText);
                } catch (NumberFormatException e) {
                    throw new FormatException(name + ": properties.scale must be a whole number, not \"" + scaleText + "\"");
                }
            }
            String neverNegative = properties.getOrDefault("never-negative", "false");
            if (!neverNegative.equals("true") && !neverNegative.equals("false")) {
                throw new FormatException(name + ": properties.never-negative must be true or false");
            }
            Rule.Properties props = new Rule.Properties(properties.getOrDefault("rounding", ""), scale,
                    properties.getOrDefault("minimum", ""), properties.getOrDefault("maximum", ""),
                    neverNegative.equals("true"), properties.getOrDefault("never-decreases-in", ""));
            Rule.Proposal pr = new Rule.Proposal(proposal.getOrDefault("by", ""), proposal.getOrDefault("at", ""),
                    proposalLists.getOrDefault("sources", List.of()), proposalLists.getOrDefault("rejected", List.of()));
            return new Rule(top.get("id"), top.get("source"), status, top.getOrDefault("sentence", ""), d, pr, props,
                    List.copyOf(examples));
        }

        private void keyValue(String trimmed, Map<String, String> into, List<String> allowed) {
            int colon = trimmed.indexOf(':');
            if (colon < 0) {
                throw error("expected \"key: value\"");
            }
            String key = trimmed.substring(0, colon).trim();
            if (!allowed.contains(key)) {
                throw error("unknown key \"" + key + "\" (allowed: " + String.join(", ", allowed) + ")");
            }
            putOnce(into, key, yaml.scalar(trimmed.substring(colon + 1)));
        }

        private void putOnce(Map<String, String> into, String key, String value) {
            if (into.put(key, value) != null) {
                throw error("\"" + key + "\" appears twice");
            }
        }

        private FormatException error(String message) {
            return new FormatException(name + " line " + lineNo + ": " + message);
        }
    }

    private static String list(List<String> values) {
        StringBuilder l = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            l.append(i == 0 ? "" : ", ").append(quote(values.get(i)));
        }
        return l.append(']').toString();
    }

    /** JSON-style quoting, which is also a valid YAML double-quoted string. */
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

    private RuleFile() {
    }
}
