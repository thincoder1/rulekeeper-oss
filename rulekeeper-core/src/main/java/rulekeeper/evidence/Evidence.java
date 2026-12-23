package rulekeeper.evidence;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;

import rulekeeper.mutation.MutationReport;
import rulekeeper.rules.CheckGenerator;
import rulekeeper.rules.Rule;
import rulekeeper.rules.RuleFile;
import rulekeeper.rules.RuleValidator;
import rulekeeper.scan.MethodFinding;
import rulekeeper.types.TypesFile;

/**
 * The evidence record for auditors: for every rule, who decided what and when, fingerprints (SHA-256) of
 * the rule file, the code it describes and its generated check, the check's test results and, if given,
 * the mutation gate's result; plus every money method that is not covered, and the tool's limits.
 *
 * <p>The same inputs always give byte-identical JSON, so the file can be signed and the signature checked
 * later ({@link Signing}). Nothing in it is decided by AI: AI proposals are listed only as "proposed by".
 */
public final class Evidence {

    public static final String FORMAT = "rulekeeper-evidence/1";

    /**
     * @param src         source root of the code the rules describe
     * @param rulesDir    folder of rule files
     * @param checksDir   test source folder holding the generated checks
     * @param testReports surefire report folder ({@code target/surefire-reports}), or null if tests were not run
     * @param pitReport   PIT {@code mutations.xml}, or null if the mutation gate was not run
     * @param commit      the version-control commit the evidence describes, or "" if not known
     * @param date        the date to record, for example {@code 2026-12-19}
     * @param typesFile   the project's types file, or null if it declares no types
     */
    public record Inputs(Path src, Path rulesDir, Path checksDir, Path testReports, Path pitReport, String commit, String date,
                         Path typesFile) {

        public Inputs(Path src, Path rulesDir, Path checksDir, Path testReports, Path pitReport, String commit, String date) {
            this(src, rulesDir, checksDir, testReports, pitReport, commit, date, null);
        }
    }

    /** Added to the limits when the project declares types. */
    static final String TYPES_LIMIT = "Inputs of declared types are built the way the types file says. Code listed under "
            + "declaredTypes.vouched was not checked by RuleKeeper: the named person took responsibility for it.";

    static final List<String> LIMITS = List.of(
            "A check proves only the recorded examples and the stated properties. Behavior between examples is not proven.",
            "Only methods classified as pure calculations are run to record examples. Methods with side effects or that depend on the clock or randomness are listed under notCovered and are not checked.",
            "Before examples are recorded, RuleKeeper follows the method through the project's classes to look for side effects. Generated checks are ordinary tests and do not repeat this.",
            "A rule marked unknown locks current behavior without claiming it is correct.",
            "AI proposals are guesses and decide nothing; only a person's decision (status and decision fields) counts.",
            "Reviewer names are self-declared in the review screen. The commit history and pull request reviews identify who changed a rule file.",
            "The mutation gate shows that checks notice the kinds of change PIT makes, not every possible change.");

    /** Builds the evidence as a JSON-ready map. */
    public static Map<String, Object> build(Inputs in) throws IOException {
        List<MutationReport.Method> methods = MutationReport.methods(in.src(), in.rulesDir());
        Map<String, MethodFinding> findings = new TreeMap<>();
        methods.forEach(m -> findings.put(m.finding().id(), m.finding()));
        Map<String, MutationReport.MethodResult> mutation = new TreeMap<>();
        MutationReport.Result mutationResult = null;
        if (in.pitReport() != null) {
            mutationResult = MutationReport.analyze(methods, MutationReport.readPit(in.pitReport()), null);
            mutationResult.methods().forEach(m -> mutation.put(m.id(), m));
        }

        TypesFile types = in.typesFile() == null ? TypesFile.NONE : TypesFile.read(in.typesFile());
        List<Object> rules = new ArrayList<>();
        Map<String, Integer> counts = new TreeMap<>();
        int checksRun = 0;
        int checksFailing = 0;
        int invalid = 0;
        Map<String, Rule> ruleById = new TreeMap<>();
        for (Map.Entry<Path, Rule> e : RuleFile.readAll(in.rulesDir()).entrySet()) {
            Rule r = e.getValue();
            ruleById.put(r.id(), r);
            String fileName = e.getKey().getFileName().toString();
            MethodFinding finding = findings.get(r.id());
            String state = state(r);
            counts.merge(state, 1, Integer::sum);

            Map<String, Object> rule = new LinkedHashMap<>();
            rule.put("id", r.id());
            rule.put("ruleFile", fileName);
            rule.put("ruleFileSha256", sha256(e.getKey()));
            rule.put("source", r.source());
            Path sourceFile = finding == null ? null : in.src().resolve(finding.sourceFile());
            rule.put("sourceFile", finding == null ? null : finding.sourceFile());
            rule.put("sourceFileSha256", sourceFile == null ? null : sha256(sourceFile));
            rule.put("state", state);
            rule.put("sentence", r.sentence());
            Map<String, Object> decision = new LinkedHashMap<>();
            decision.put("by", r.decision().by());
            decision.put("at", r.decision().at());
            decision.put("reason", r.decision().reason());
            decision.put("secondApprover", r.decision().secondApprover());
            decision.put("secondApprovedAt", r.decision().secondApprovedAt());
            rule.put("decision", decision);
            rule.put("proposedBy", r.proposal().isEmpty() ? null : r.proposal().by() + " on " + r.proposal().at());
            rule.put("examples", (long) r.examples().size());
            rule.put("properties", properties(r.properties()));
            List<String> problems = RuleValidator.validate(r, finding, types);
            if (!problems.isEmpty() && r.status() != Rule.Status.DRAFT) {
                invalid++;
            }
            rule.put("problems", new ArrayList<>(problems));

            Map<String, Object> check = new LinkedHashMap<>();
            if (finding == null) {
                check.put("none", "method not found in the source");
            } else {
                CheckGenerator.Generated g = CheckGenerator.generate(r, fileName, finding, types);
                if (!g.generated()) {
                    check.put("none", g.skipReason());
                } else {
                    Path file = in.checksDir().resolve(g.relativePath());
                    boolean exists = Files.isRegularFile(file);
                    check.put("file", g.relativePath());
                    check.put("sha256", exists ? sha256(file) : null);
                    check.put("upToDate", exists && Files.readString(file, StandardCharsets.UTF_8).equals(g.source()));
                    Map<String, Object> results = testResults(in.testReports(), g.relativePath());
                    check.put("testResults", results);
                    if (results != null) {
                        checksRun++;
                        if ((Long) results.get("failures") + (Long) results.get("errors") > 0) {
                            checksFailing++;
                        }
                    }
                }
            }
            rule.put("check", check);
            MutationReport.MethodResult mr = mutation.get(r.id());
            rule.put("mutation", mr == null ? null : mutationOf(mr));
            rules.add(rule);
        }

        List<Object> notCovered = new ArrayList<>();
        for (MutationReport.Method m : methods) {
            MethodFinding f = m.finding();
            Rule r = ruleById.get(f.id());
            if (r == null || !r.locksBehavior()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("method", f.id());
                item.put("sourceFile", f.sourceFile());
                item.put("reason", r != null ? "rule is " + state(r) + "; it produces no check"
                        : f.category() != MethodFinding.Category.PURE_CALCULATION
                        ? "not run: " + String.join("; ", f.reasons())
                        : "pure calculation with no rule file: the sampler could not run it (see the sample report) or its rule was never drafted");
                notCovered.add(item);
            }
        }
        // helpers reached only through other methods' checks are covered by them; say so instead of hiding them
        for (MutationReport.MethodResult mr : mutation.values()) {
            if (!ruleById.containsKey(mr.id()) || !ruleById.get(mr.id()).locksBehavior()) {
                for (Object o : notCovered) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> item = (Map<String, Object>) o;
                    if (item.get("method").equals(mr.id())) {
                        item.put("reason", item.get("reason") + "; exercised through " + mr.coverage().replace("no rule of its own; reached through ", ""));
                        item.put("mutation", mutationOf(mr));
                    }
                }
            }
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("rules", (long) rules.size());
        for (String s : List.of("approved", "unknown", "bug claimed (awaiting second approver)", "bug confirmed", "draft")) {
            summary.put(s, (long) counts.getOrDefault(s, 0));
        }
        summary.put("invalidRules", (long) invalid);
        summary.put("moneyMethods", (long) methods.size());
        summary.put("moneyMethodsNotCovered", (long) notCovered.size());
        summary.put("checkClassesWithTestResults", (long) checksRun);
        summary.put("checkClassesFailing", (long) checksFailing);
        if (mutationResult != null) {
            Map<String, Object> mut = new LinkedHashMap<>();
            mut.put("passed", mutationResult.passed());
            mut.put("changesMade", (long) mutationResult.methods().stream().mapToInt(MutationReport.MethodResult::realMutants).sum());
            mut.put("changesNoticed", (long) mutationResult.methods().stream().mapToInt(MutationReport.MethodResult::realNoticed).sum());
            mut.put("problems", new ArrayList<Object>(mutationResult.problems()));
            mut.put("checksThatNeverFailed", new ArrayList<Object>(mutationResult.warnings()));
            summary.put("mutationGate", mut);
        } else {
            summary.put("mutationGate", null);
        }

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", FORMAT);
        root.put("date", in.date());
        root.put("commit", in.commit());
        root.put("tool", "RuleKeeper " + version());
        root.put("summary", summary);
        root.put("rules", rules);
        root.put("notCovered", notCovered);
        List<Object> limits = new ArrayList<>(LIMITS);
        if (in.typesFile() != null) {
            root.put("declaredTypes", declaredTypes(types, in));
            limits.add(TYPES_LIMIT);
        }
        root.put("limits", limits);
        return root;
    }

    /** The types file: its fingerprint, how each type is built, the fingerprint of its source, and who vouched for what. */
    private static Map<String, Object> declaredTypes(TypesFile types, Inputs in) throws IOException {
        Map<String, Object> declared = new LinkedHashMap<>();
        declared.put("file", in.typesFile().getFileName().toString());
        declared.put("fileSha256", sha256(in.typesFile()));
        List<Object> list = new ArrayList<>();
        for (TypesFile.ValueType t : types.types()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", t.type());
            item.put("builtWith", t.signature());
            String source = sourceFile(t.type(), in.src());
            item.put("sourceFile", source);
            item.put("sourceFileSha256", source == null ? null : sha256(in.src().resolve(source)));
            list.add(item);
        }
        declared.put("types", list);
        List<Object> vouched = new ArrayList<>();
        for (TypesFile.Vouch v : types.vouches()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", v.code());
            item.put("by", v.by());
            item.put("at", v.at());
            item.put("reason", v.reason());
            vouched.add(item);
        }
        declared.put("vouched", vouched);
        return declared;
    }

    /** The file of a class in the source folder, trying the enclosing class for nested ones; null if it is elsewhere. */
    private static String sourceFile(String type, Path src) {
        for (String name = type; name.contains("."); name = name.substring(0, name.lastIndexOf('.'))) {
            String file = name.replace('.', '/') + ".java";
            if (Files.isRegularFile(src.resolve(file))) {
                return file;
            }
        }
        return null;
    }

    /** A readable copy of the evidence for people. The signed record is the JSON. */
    @SuppressWarnings("unchecked")
    public static String markdown(Map<String, Object> e) {
        Map<String, Object> s = (Map<String, Object>) e.get("summary");
        StringBuilder md = new StringBuilder("# RuleKeeper evidence\n\n");
        md.append("Date: ").append(e.get("date")).append(" · Commit: ").append(blank(e.get("commit"), "not recorded"))
                .append(" · ").append(e.get("tool")).append("\n\n");
        md.append("This page is a readable copy of `evidence.json`. The JSON file is the record that is signed; "
                + "check it with `rulekeeper verify-evidence`.\n\n## Summary\n\n");
        md.append("- Rules: ").append(s.get("rules")).append(" (approved ").append(s.get("approved"))
                .append(", unknown ").append(s.get("unknown"))
                .append(", bug claimed and awaiting a second approver ").append(s.get("bug claimed (awaiting second approver)"))
                .append(", bug confirmed ").append(s.get("bug confirmed")).append(", draft ").append(s.get("draft")).append(")\n");
        md.append("- Invalid rules: ").append(s.get("invalidRules")).append('\n');
        md.append("- Money methods found: ").append(s.get("moneyMethods")).append("; not covered by a check: ")
                .append(s.get("moneyMethodsNotCovered")).append(" (listed below)\n");
        md.append("- Check classes with test results: ").append(s.get("checkClassesWithTestResults"))
                .append("; failing: ").append(s.get("checkClassesFailing")).append('\n');
        Map<String, Object> mut = (Map<String, Object>) s.get("mutationGate");
        if (mut == null) {
            md.append("- Mutation gate: not run for this evidence\n");
        } else {
            md.append("- Mutation gate: ").append(Boolean.TRUE.equals(mut.get("passed")) ? "passed" : "FAILED")
                    .append("; checks noticed ").append(mut.get("changesNoticed")).append(" of ").append(mut.get("changesMade"))
                    .append(" deliberate changes\n");
        }
        md.append("\n## Rules\n\n| Rule | State | Decided by | Check | Tests |\n|---|---|---|---|---|\n");
        for (Object o : (List<Object>) e.get("rules")) {
            Map<String, Object> r = (Map<String, Object>) o;
            Map<String, Object> d = (Map<String, Object>) r.get("decision");
            Map<String, Object> c = (Map<String, Object>) r.get("check");
            String who = blank(d.get("by"), "-") + (blank(d.get("at"), "").isEmpty() ? "" : " (" + d.get("at") + ")")
                    + (blank(d.get("secondApprover"), "").isEmpty() ? "" : "; confirmed by " + d.get("secondApprover")
                    + (blank(d.get("secondApprovedAt"), "").isEmpty() ? "" : " (" + d.get("secondApprovedAt") + ")"));
            String check = c.containsKey("none") ? "none: " + c.get("none")
                    : (Boolean.TRUE.equals(c.get("upToDate")) ? "up to date" : "OUT OF DATE or missing");
            Map<String, Object> t = c.containsKey("none") ? null : (Map<String, Object>) c.get("testResults");
            String tests = t == null ? "-" : t.get("tests") + " run, " + ((Long) t.get("failures") + (Long) t.get("errors")) + " failed";
            md.append("| `").append(r.get("id")).append("` | ").append(cell(String.valueOf(r.get("state")))).append(" | ")
                    .append(cell(who)).append(" | ").append(cell(check)).append(" | ").append(tests).append(" |\n");
        }
        md.append("\n## Not covered\n\n");
        List<Object> nc = (List<Object>) e.get("notCovered");
        if (nc.isEmpty()) {
            md.append("Every money method found has a check.\n");
        }
        for (Object o : nc) {
            Map<String, Object> n = (Map<String, Object>) o;
            md.append("- `").append(n.get("method")).append("`: ").append(n.get("reason")).append('\n');
        }
        Map<String, Object> declared = (Map<String, Object>) e.get("declaredTypes");
        if (declared != null) {
            md.append("\n## Declared types\n\nFrom `").append(declared.get("file")).append("`:\n\n");
            for (Object o : (List<Object>) declared.get("types")) {
                Map<String, Object> t = (Map<String, Object>) o;
                md.append("- `").append(t.get("type")).append("` is built with `").append(t.get("builtWith")).append("`\n");
            }
            for (Object o : (List<Object>) declared.get("vouched")) {
                Map<String, Object> v = (Map<String, Object>) o;
                md.append("- ").append(v.get("by")).append(" vouched for `").append(v.get("code")).append("` on ").append(v.get("at"))
                        .append(": ").append(v.get("reason")).append('\n');
            }
        }
        md.append("\n## Limits\n\n");
        ((List<Object>) e.get("limits")).forEach(l -> md.append("- ").append(l).append('\n'));
        return md.toString();
    }

    static String sha256(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String state(Rule r) {
        return switch (r.status()) {
            case DRAFT -> "draft";
            case APPROVED -> "approved";
            case UNKNOWN -> "unknown";
            case BUG -> r.awaitingSecondApprover() ? "bug claimed (awaiting second approver)" : "bug confirmed";
        };
    }

    private static List<Object> properties(Rule.Properties p) {
        List<Object> out = new ArrayList<>();
        if (!p.rounding().isBlank()) {
            out.add("rounding " + p.rounding());
        }
        if (p.scale() != null) {
            out.add("scale " + p.scale());
        }
        if (!p.minimum().isBlank()) {
            out.add("minimum " + p.minimum());
        }
        if (!p.maximum().isBlank()) {
            out.add("maximum " + p.maximum());
        }
        if (p.neverNegative()) {
            out.add("never negative");
        }
        if (!p.neverDecreasesIn().isBlank()) {
            out.add("never decreases in " + p.neverDecreasesIn());
        }
        return out;
    }

    private static Map<String, Object> mutationOf(MutationReport.MethodResult mr) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("changesMade", (long) mr.realMutants());
        m.put("changesNoticed", (long) mr.realNoticed());
        List<Object> missed = new ArrayList<>();
        mr.notNoticed().forEach(x -> missed.add("line " + x.line() + ": " + x.description()));
        m.put("notNoticed", missed);
        return m;
    }

    /** Test counts from the surefire report for a generated check, or null if there is none. */
    private static Map<String, Object> testResults(Path reports, String relativePath) throws IOException {
        if (reports == null) {
            return null;
        }
        String className = relativePath.replace('/', '.').replaceAll("\\.java$", "");
        Path xml = reports.resolve("TEST-" + className + ".xml");
        if (!Files.isRegularFile(xml)) {
            return null;
        }
        try (InputStream inStream = Files.newInputStream(xml)) {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Element suite = f.newDocumentBuilder().parse(inStream).getDocumentElement();
            Map<String, Object> t = new LinkedHashMap<>();
            for (String a : List.of("tests", "failures", "errors", "skipped")) {
                String v = suite.getAttribute(a);
                t.put(a, v.isEmpty() ? 0L : Long.parseLong(v));
            }
            return t;
        } catch (IOException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IOException("Cannot read test report " + xml + ": " + ex.getMessage(), ex);
        }
    }

    private static String version() {
        String v = Evidence.class.getPackage().getImplementationVersion();
        return v == null ? "(version unknown: not run from its jar)" : v;
    }

    private static String blank(Object o, String otherwise) {
        return o == null || o.toString().isBlank() ? otherwise : o.toString();
    }

    private static String cell(String s) {
        return s.replace("|", "\\|").replace("\n", " ");
    }

    private Evidence() {
    }
}
