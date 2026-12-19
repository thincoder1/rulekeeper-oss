package rulekeeper.mutation;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import rulekeeper.rules.CheckGenerator;
import rulekeeper.rules.Rule;
import rulekeeper.scan.MethodFinding;

/**
 * Reads a PIT mutation report ({@code mutations.xml}, produced with {@code fullMutationMatrix}) and says,
 * for the rule-covered money methods a change touched, whether the generated checks can fail.
 *
 * <p>PIT makes small deliberate changes ("mutants") to the code, such as {@code <} to {@code <=} or a
 * scale of 2 to 3, and runs the generated checks against each one. A mutant that replaces the result
 * with {@code null} is counted as trivial: any check notices it, so it proves nothing about a check.
 *
 * <ul>
 *   <li>Problem (the gate fails): a touched rule-covered method where no generated check notices any real
 *       mutant, so the rule's checks could not fail on the kinds of change PIT makes.</li>
 *   <li>Warning: a single check (one test method, such as a property) that never noticed a real mutant.
 *       The rule is still protected by its other checks.</li>
 *   <li>Listed for a person: each mutant no check noticed. Some give the same result as the original
 *       (for example {@code <} to {@code <=} where both branches return the same amount at the boundary);
 *       others are real gaps.</li>
 * </ul>
 */
public final class MutationReport {

    /** A money method with the lines it spans, its rule (if any) and its generated check class name. */
    public record Method(MethodFinding finding, int firstLine, int lastLine, Rule rule) {

        boolean locked() {
            return rule != null && rule.locksBehavior();
        }

        boolean contains(String binaryClass, String name, int line) {
            return finding.binaryClassName().equals(binaryClass) && finding.methodName().equals(name)
                    && line >= firstLine && line <= lastLine;
        }
    }

    /** One generated check: a test method in a generated check class. */
    public record Check(String testClass, String testMethod) implements Comparable<Check> {
        @Override
        public int compareTo(Check o) {
            return Comparator.comparing(Check::testClass).thenComparing(Check::testMethod).compare(this, o);
        }

        @Override
        public String toString() {
            return testClass + "." + testMethod;
        }
    }

    /** One mutant from the PIT report. */
    public record Mutant(String mutatedClass, String mutatedMethod, int line, String status, String description,
                         Set<Check> killedBy, Set<Check> reachedBy) {

        boolean trivial() {
            return description.startsWith("replaced return value with null");
        }

        boolean noticed() {
            return status.equals("KILLED") || status.equals("TIMED_OUT") || status.equals("MEMORY_ERROR");
        }
    }

    /** What the gate found for one touched method. */
    public record MethodResult(String id, String coverage, int realMutants, int realNoticed, int trivialMutants,
                               List<Mutant> notNoticed, boolean problem) {
    }

    /** One check's record over the real mutants of the methods it reached. */
    public record CheckResult(Check check, int realMutantsRun, int realNoticed) {
    }

    public record Result(List<MethodResult> methods, List<CheckResult> checks, List<String> problems,
                         List<String> warnings, List<String> notCovered, int mutantsOutsideScope) {
        public boolean passed() {
            return problems.isEmpty();
        }
    }

    private static final Pattern TEST_CLASS = Pattern.compile("\\[class:([^\\]]+)\\]");
    private static final Pattern TEST_METHOD = Pattern.compile("\\[(?:method|test-template):([^(\\]]+)");

    /** Every money method in {@code src} with the lines it spans and its rule from {@code rulesDir}, if any. */
    public static List<Method> methods(Path src, Path rulesDir) throws IOException {
        Map<String, Rule> rules = new TreeMap<>();
        for (Rule rule : rulekeeper.rules.RuleFile.readAll(rulesDir).values()) {
            rules.put(rule.id(), rule);
        }
        List<Method> methods = new ArrayList<>();
        for (MethodFinding f : new rulekeeper.scan.MoneyScanner().scan(src)) {
            rulekeeper.scan.MethodSource source = rulekeeper.scan.MethodSource.of(src, f);
            methods.add(new Method(f, f.line(), source.lastLine(), rules.get(f.id())));
        }
        return methods;
    }

    /** Binary names of the classes holding touched rule-covered methods: what PIT should mutate. */
    public static List<String> targets(List<Method> methods, ChangedLines changed) {
        Set<String> classes = new TreeSet<>();
        for (Method m : methods) {
            if (m.locked() && touched(m, changed)) {
                classes.add(m.finding().binaryClassName());
            }
        }
        return List.copyOf(classes);
    }

    public static Result analyze(List<Method> methods, List<Mutant> mutants, ChangedLines changed) {
        Map<String, Method> bySimpleCheckClass = new TreeMap<>();
        for (Method m : methods) {
            if (m.locked()) {
                bySimpleCheckClass.put(CheckGenerator.checkClassName(m.finding()), m);
            }
        }
        Map<Method, List<Mutant>> perMethod = new java.util.LinkedHashMap<>();
        methods.stream().sorted(Comparator.comparing(m -> m.finding().id())).forEach(m -> perMethod.put(m, new ArrayList<>()));
        int outside = 0;
        for (Mutant mutant : mutants) {
            Method owner = null;
            for (Method m : methods) {
                if (m.contains(mutant.mutatedClass(), mutant.mutatedMethod(), mutant.line())) {
                    owner = m;
                    break;
                }
            }
            if (owner == null || !touched(owner, changed)) {
                outside++;
            } else {
                perMethod.get(owner).add(mutant);
            }
        }

        List<MethodResult> results = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        List<String> notCovered = new ArrayList<>();
        Map<Check, int[]> checkCounts = new TreeMap<>();
        for (Map.Entry<Method, List<Mutant>> e : perMethod.entrySet()) {
            Method m = e.getKey();
            List<Mutant> ms = e.getValue();
            if (!touched(m, changed)) {
                continue;
            }
            boolean reached = ms.stream().anyMatch(x -> !x.reachedBy().isEmpty());
            if (!m.locked() && !reached) {
                notCovered.add(m.finding().id() + (ms.isEmpty() ? " (not mutated)" : "") + ": no approved or unknown rule, and no generated check runs it");
                continue;
            }
            if (ms.isEmpty()) {
                notCovered.add(m.finding().id() + ": rule-covered, but PIT made no mutants here (was the class in the PIT run?)");
                continue;
            }
            List<Mutant> real = ms.stream().filter(x -> !x.trivial()).toList();
            int noticed = (int) real.stream().filter(Mutant::noticed).count();
            List<Mutant> missed = real.stream().filter(x -> !x.noticed())
                    .sorted(Comparator.comparingInt(Mutant::line).thenComparing(Mutant::description)).toList();
            String coverage = m.locked() ? "rule " + m.rule().status().name().toLowerCase()
                    : "no rule of its own; reached through " + checksOwners(ms, bySimpleCheckClass);
            boolean problem = !real.isEmpty() && noticed == 0;
            if (problem) {
                problems.add(m.finding().id() + ": the generated checks noticed none of " + real.size()
                        + " changes PIT made to this method, so they could not fail on such a change");
            }
            results.add(new MethodResult(m.finding().id(), coverage, real.size(), noticed, ms.size() - real.size(), missed, problem));
            for (Mutant x : real) {
                for (Check c : x.reachedBy()) {
                    if (bySimpleCheckClass.containsKey(c.testClass())) {
                        int[] count = checkCounts.computeIfAbsent(c, k -> new int[2]);
                        count[0]++;
                        if (x.killedBy().contains(c)) {
                            count[1]++;
                        }
                    }
                }
            }
        }
        List<CheckResult> checks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (Map.Entry<Check, int[]> e : checkCounts.entrySet()) {
            checks.add(new CheckResult(e.getKey(), e.getValue()[0], e.getValue()[1]));
            if (e.getValue()[1] == 0) {
                warnings.add(e.getKey() + " ran against " + e.getValue()[0]
                        + " changes and noticed none; it adds no protection beyond the rule's other checks here");
            }
        }
        return new Result(results, checks, problems, warnings, notCovered, outside);
    }

    /** Reads PIT's {@code mutations.xml}. */
    public static List<Mutant> readPit(Path xml) throws IOException {
        try (InputStream in = Files.newInputStream(xml)) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setExpandEntityReferences(false);
            Document doc = factory.newDocumentBuilder().parse(in);
            NodeList nodes = doc.getElementsByTagName("mutation");
            List<Mutant> out = new ArrayList<>();
            for (int i = 0; i < nodes.getLength(); i++) {
                Element e = (Element) nodes.item(i);
                Set<Check> killed = checks(text(e, "killingTests"));
                Set<Check> reached = new LinkedHashSet<>(killed);
                reached.addAll(checks(text(e, "succeedingTests")));
                reached.addAll(checks(text(e, "coveringTests")));
                out.add(new Mutant(text(e, "mutatedClass"), text(e, "mutatedMethod"), Integer.parseInt(text(e, "lineNumber")),
                        e.getAttribute("status"), text(e, "description"), killed, reached));
            }
            return out;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Cannot read PIT report " + xml + ": " + e.getMessage(), e);
        }
    }

    /** The report for people: what was mutated, what the checks noticed, and what needs a look. */
    public static String markdown(Result r, String scope) {
        StringBuilder md = new StringBuilder();
        md.append("# Mutation gate\n\n");
        md.append("Scope: ").append(scope).append(".\n\n");
        md.append("PIT made small deliberate changes (mutants) to the rule-covered money methods and ran the generated "
                + "checks against each. A check that never fails on any change protects nothing. Mutants that only "
                + "replace the result with null are left out of the counts: any check notices them.\n\n");
        md.append("**Result: ").append(r.passed() ? "passed" : "FAILED").append("**");
        md.append(r.passed() ? ": every touched rule-covered method has checks that notice changes.\n\n"
                : ": some touched rule-covered methods have checks that notice no change.\n\n");
        if (!r.problems().isEmpty()) {
            md.append("## Problems (the gate fails)\n\n");
            r.problems().forEach(p -> md.append("- ").append(p).append('\n'));
            md.append('\n');
        }
        md.append("## Methods\n\n");
        if (r.methods().isEmpty()) {
            md.append("No touched rule-covered method was mutated.\n\n");
        } else {
            md.append("| Method | Covered by | Changes noticed | Not noticed |\n|---|---|---|---|\n");
            for (MethodResult m : r.methods()) {
                md.append("| `").append(m.id()).append("` | ").append(m.coverage()).append(" | ")
                        .append(m.realNoticed()).append(" of ").append(m.realMutants()).append(" | ")
                        .append(m.notNoticed().size()).append(" |\n");
            }
            md.append('\n');
        }
        List<MethodResult> withMissed = r.methods().stream().filter(m -> !m.notNoticed().isEmpty()).toList();
        if (!withMissed.isEmpty()) {
            md.append("## Changes no check noticed (for a person to judge)\n\n");
            md.append("Some of these give the same result as the original code, so no check could notice them. "
                    + "Others are gaps: add a recorded example that tells the two apart, or a property.\n\n");
            for (MethodResult m : withMissed) {
                for (Mutant x : m.notNoticed()) {
                    md.append("- `").append(m.id()).append("` line ").append(x.line()).append(": ")
                            .append(x.description()).append('\n');
                }
            }
            md.append('\n');
        }
        if (!r.warnings().isEmpty()) {
            md.append("## Checks that never failed (warnings)\n\n");
            r.warnings().forEach(w -> md.append("- ").append(w).append('\n'));
            md.append('\n');
        }
        if (!r.notCovered().isEmpty()) {
            md.append("## Money methods in scope that no rule check covers\n\n");
            r.notCovered().forEach(n -> md.append("- ").append(n).append('\n'));
            md.append('\n');
        }
        md.append("Mutants outside the touched rule-covered methods (not judged): ").append(r.mutantsOutsideScope()).append(".\n");
        return md.toString();
    }

    private static boolean touched(Method m, ChangedLines changed) {
        return changed == null || changed.touches(m.finding().sourceFile(), m.firstLine(), m.lastLine());
    }

    private static String checksOwners(List<Mutant> ms, Map<String, Method> bySimpleCheckClass) {
        Set<String> owners = new TreeSet<>();
        for (Mutant x : ms) {
            for (Check c : x.reachedBy()) {
                Method owner = bySimpleCheckClass.get(c.testClass());
                if (owner != null) {
                    owners.add("`" + owner.finding().methodName() + "`");
                }
            }
        }
        return owners.isEmpty() ? "no generated check" : "the checks of " + String.join(", ", owners);
    }

    private static Set<Check> checks(String list) {
        Set<Check> out = new LinkedHashSet<>();
        if (list.isBlank()) {
            return out;
        }
        for (String test : list.split("\\|")) {
            Matcher cls = TEST_CLASS.matcher(test);
            Matcher method = TEST_METHOD.matcher(test);
            if (cls.find() && method.find()) {
                String fqcn = cls.group(1);
                out.add(new Check(fqcn.substring(fqcn.lastIndexOf('.') + 1), method.group(1)));
            }
        }
        return out;
    }

    private static String text(Element e, String tag) {
        NodeList list = e.getElementsByTagName(tag);
        if (list.getLength() == 0) {
            return "";
        }
        Node n = list.item(0);
        return n.getTextContent() == null ? "" : n.getTextContent().strip();
    }

    private MutationReport() {
    }
}
