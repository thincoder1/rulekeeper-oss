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

import java.time.LocalDate;
import java.util.ServiceLoader;
import java.util.TreeMap;

import rulekeeper.evidence.Evidence;
import rulekeeper.evidence.EvidenceVerifier;
import rulekeeper.evidence.Json;
import rulekeeper.evidence.Signing;
import rulekeeper.mutation.ChangedLines;
import rulekeeper.mutation.MutationReport;
import rulekeeper.propose.ProposalRunner;
import rulekeeper.propose.RuleProposer;

import rulekeeper.report.ReportWriter;
import rulekeeper.review.ReviewServer;
import rulekeeper.rules.CheckGenerator;
import rulekeeper.rules.Rule;
import rulekeeper.rules.RuleDrafter;
import rulekeeper.rules.RuleFile;
import rulekeeper.rules.RuleValidator;
import rulekeeper.sample.BehaviorDiff;
import rulekeeper.sample.BehaviorSampler;
import rulekeeper.sample.ExampleTable;
import rulekeeper.sample.ValueTypes;
import rulekeeper.scan.CallTracer;
import rulekeeper.scan.MethodFinding;
import rulekeeper.scan.MethodSource;
import rulekeeper.scan.MoneyScanner;
import rulekeeper.types.TypesFile;

/**
 * Command-line entry point. {@link #usage()} lists every command with its options; {@code --help} prints it.
 *
 * <p>Exit codes: 0 success, 1 recorded behavior changed ({@code diff}), 2 usage or input error, 3 invalid rules
 * ({@code checks}), 4 mutation gate failed ({@code mutation}), 5 evidence not verified ({@code verify-evidence}).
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
                case "rules" -> rules(options);
                case "checks" -> checks(options);
                case "propose" -> propose(options);
                case "mutation-targets" -> mutationTargets(options);
                case "mutation" -> mutation(options);
                case "review" -> review(options);
                case "keygen" -> keygen(options);
                case "evidence" -> evidence(options);
                case "verify-evidence" -> verifyEvidence(options);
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
        List<ValueTypes.Status> types = new ArrayList<>();
        List<ExampleTable> tables = sampleAll(findings, classes, maxCases, options, types);
        ReportWriter.write(out, findings, tables, types);
        long sampled = tables.stream().filter(ExampleTable::sampled).count();
        long rows = tables.stream().mapToLong(t -> t.rows().size()).sum();
        System.out.printf("Found %d money methods; sampled %d with %d recorded examples. Report: %s%n",
                findings.size(), sampled, rows, out.resolve("report.md"));
        long missing = tables.stream().filter(t -> !t.sampled() && t.skipReason().contains(ValueTypes.ADD_SOURCE)).count();
        if (missing > 0) {
            System.out.printf("%d %s not run because %s code whose source was not given. If it is your own code in another"
                    + " module, add its source folder with --follow-src.%n", missing, missing == 1 ? "method was" : "methods were",
                    missing == 1 ? "it reaches" : "they reach");
        }
        printRefusedTypes(types);
        return 0;
    }

    /** @param statuses receives what became of each declared type */
    private static List<ExampleTable> sampleAll(List<MethodFinding> findings, String classes, int maxCases,
                                                Map<String, String> options, List<ValueTypes.Status> statuses) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (String entry : classes.split(File.pathSeparator)) {
            urls.add(Path.of(entry).toUri().toURL());
        }
        TypesFile file = typesFile(options);
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), Main.class.getClassLoader())) {
            List<Path> sources = new ArrayList<>(List.of(required(options, "--src")));
            if (options.containsKey("--follow-src")) {
                for (String entry : options.get("--follow-src").split(File.pathSeparator)) {
                    if (!Files.isDirectory(Path.of(entry))) {
                        throw new IllegalArgumentException("Not found: " + entry);
                    }
                    sources.add(Path.of(entry));
                }
            }
            try (CallTracer tracer = new CallTracer(sources, classes, ValueTypes.binaryNames(file, loader))) {
                ValueTypes types = new ValueTypes(file, loader, tracer);
                statuses.addAll(types.statuses());
                return new BehaviorSampler(loader, maxCases, types).sampleAll(findings);
            }
        }
    }

    private static TypesFile typesFile(Map<String, String> options) throws Exception {
        return options.containsKey("--types") ? TypesFile.read(required(options, "--types")) : TypesFile.NONE;
    }

    private static void printRefusedTypes(List<ValueTypes.Status> types) {
        List<ValueTypes.Status> refused = types.stream().filter(t -> t.refusal() != null).toList();
        if (!refused.isEmpty()) {
            System.out.println("\nDeclared types that cannot be used:");
            refused.forEach(t -> System.out.println("  - " + t.type().type() + ": " + t.refusal()));
        }
    }

    private static int rules(Map<String, String> options) throws Exception {
        Path src = required(options, "--src");
        String classes = options.get("--classes");
        if (classes == null) {
            throw new IllegalArgumentException("Missing --classes (the compiled classes folder, e.g. target/classes)");
        }
        Path rulesDir = required(options, "--rules", false);
        int maxCases = Integer.parseInt(options.getOrDefault("--max-cases", "60"));
        List<ValueTypes.Status> types = new ArrayList<>();
        List<ExampleTable> tables = sampleAll(new MoneyScanner().scan(src), classes, maxCases, options, types);
        RuleDrafter.Result r = RuleDrafter.draft(rulesDir, tables);
        System.out.printf("Rules in %s: %d new drafts, %d drafts refreshed, %d decided rules left as they are.%n",
                rulesDir, r.created().size(), r.refreshed().size(), r.decidedUntouched().size());
        printRefusedTypes(types);
        if (!r.notSampled().isEmpty()) {
            System.out.println("\nNo rule drafted (method not run):");
            r.notSampled().forEach(line -> System.out.println("  - " + line));
        }
        if (!r.noLongerFound().isEmpty()) {
            System.out.println("\nRule files whose method was not found or not sampled this time (a person must review them):");
            r.noLongerFound().forEach(line -> System.out.println("  - " + line));
        }
        return 0;
    }

    private static int checks(Map<String, String> options) throws Exception {
        Path src = required(options, "--src");
        Path rulesDir = required(options, "--rules");
        Path out = required(options, "--out", false);
        Map<String, MethodFinding> byId = new HashMap<>();
        for (MethodFinding f : new MoneyScanner().scan(src)) {
            byId.put(f.id(), f);
        }
        TypesFile types = typesFile(options);
        Map<Path, Rule> rules = RuleFile.readAll(rulesDir);
        List<String> invalid = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        Map<Path, String> files = new TreeMap<>();
        int approved = 0;
        int unknown = 0;
        int awaiting = 0;
        for (Map.Entry<Path, Rule> entry : rules.entrySet()) {
            Rule rule = entry.getValue();
            String fileName = entry.getKey().getFileName().toString();
            MethodFinding finding = byId.get(rule.id());
            List<String> problems = RuleValidator.validate(rule, finding, types);
            if (!problems.isEmpty()) {
                if (rule.status() == Rule.Status.DRAFT) {
                    skipped.add(rule.id() + ": draft (also: " + String.join("; ", problems) + ")");
                } else {
                    problems.forEach(p -> invalid.add(fileName + ": " + p));
                }
                continue;
            }
            CheckGenerator.Generated g = CheckGenerator.generate(rule, fileName, finding, types);
            if (!g.generated()) {
                skipped.add(rule.id() + ": " + g.skipReason());
                continue;
            }
            files.put(out.resolve(g.relativePath()), g.source());
            if (rule.status() == Rule.Status.APPROVED) {
                approved++;
            } else if (rule.awaitingSecondApprover()) {
                awaiting++;
            } else {
                unknown++;
            }
        }
        if (!invalid.isEmpty()) {
            System.err.println("No checks written: these rules are not valid.\n");
            invalid.forEach(line -> System.err.println("  - " + line));
            return 3;
        }
        int removed = removeStale(out, files.keySet());
        for (Map.Entry<Path, String> f : files.entrySet()) {
            Files.createDirectories(f.getKey().getParent());
            Files.writeString(f.getKey(), f.getValue(), StandardCharsets.UTF_8);
        }
        System.out.printf("Wrote %d checks to %s (%d approved, %d unknown: current behavior locked%s). Removed %d stale checks.%n",
                files.size(), out, approved, unknown,
                awaiting == 0 ? "" : ", " + awaiting + " bug claims awaiting a second approver: still locked", removed);
        if (!skipped.isEmpty()) {
            System.out.println("\nNo check for:");
            skipped.forEach(line -> System.out.println("  - " + line));
        }
        return 0;
    }

    private static int propose(Map<String, String> options) throws Exception {
        Path src = required(options, "--src");
        Path rulesDir = required(options, "--rules");
        String name = options.get("--proposer");
        if (name == null) {
            throw new IllegalArgumentException("Missing --proposer (for example: claude)");
        }
        RuleProposer.Factory factory = null;
        List<String> available = new ArrayList<>();
        for (RuleProposer.Factory f : ServiceLoader.load(RuleProposer.Factory.class)) {
            available.add(f.name());
            if (f.name().equals(name)) {
                factory = f;
            }
        }
        if (factory == null) {
            System.err.println("No rule proposer named \"" + name + "\" on the class path. Available: "
                    + (available.isEmpty() ? "none (add a proposer module, for example rulekeeper-ai-claude, to the class path)"
                    : String.join(", ", available)));
            return 2;
        }
        RuleProposer proposer = factory.create(options);
        Map<String, MethodFinding> byId = new HashMap<>();
        for (MethodFinding f : new MoneyScanner().scan(src)) {
            byId.put(f.id(), f);
        }
        int maxExamples = Integer.parseInt(options.getOrDefault("--max-examples", "40"));
        System.out.println("Proposing rules with " + proposer.describe()
                + ". Only each draft method's source, its class's fields and its recorded examples are sent.");
        ProposalRunner.Result r = ProposalRunner.run(rulesDir, src, byId, proposer, LocalDate.now().toString(), maxExamples);
        System.out.printf("%nProposed: %d. Declined or failed: %d. Already proposed: %d. Decided (left alone): %d.%n",
                r.proposed().size(), r.declined().size(), r.alreadyProposed().size(), r.notDraft().size());
        if (!r.declined().isEmpty()) {
            System.out.println("\nNo proposal written for:");
            r.declined().forEach(line -> System.out.println("  - " + line));
        }
        if (!r.methodNotFound().isEmpty()) {
            System.out.println("\nDraft rules whose method was not found in the source:");
            r.methodNotFound().forEach(id -> System.out.println("  - " + id));
        }
        System.out.println("\nProposals are guesses. Review each rule file and set its status; nothing was approved.");
        return 0;
    }

    /** Deletes generated check files (recognised by their first line) that this run did not produce. */
    /** Prints the classes PIT should mutate: those holding approved or unknown rules touched by the change. */
    private static int mutationTargets(Map<String, String> options) throws Exception {
        Path src = required(options, "--src");
        Path rulesDir = required(options, "--rules");
        List<MutationReport.Method> methods = mutationMethods(src, rulesDir);
        System.out.println(String.join(",", MutationReport.targets(methods, changedLines(options))));
        return 0;
    }

    /** Reads PIT's report and judges whether the generated checks of touched rule-covered methods can fail. */
    private static int mutation(Map<String, String> options) throws Exception {
        Path src = required(options, "--src");
        Path rulesDir = required(options, "--rules");
        Path pit = required(options, "--pit-report");
        ChangedLines changed = changedLines(options);
        List<MutationReport.Method> methods = mutationMethods(src, rulesDir);
        MutationReport.Result r = MutationReport.analyze(methods, MutationReport.readPit(pit), changed);
        String scope = changed == null ? "every rule-covered money method" : "rule-covered money methods touched by "
                + options.get("--diff");
        String md = MutationReport.markdown(r, scope);
        String out = options.get("--out");
        if (out != null) {
            Path file = Path.of(out);
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, md);
        }
        int real = r.methods().stream().mapToInt(MutationReport.MethodResult::realMutants).sum();
        int noticed = r.methods().stream().mapToInt(MutationReport.MethodResult::realNoticed).sum();
        System.out.printf("Mutation gate %s: %d methods judged, checks noticed %d of %d changes; %d problems, %d checks that never failed.%n",
                r.passed() ? "passed" : "FAILED", r.methods().size(), noticed, real, r.problems().size(), r.warnings().size());
        r.problems().forEach(p -> System.out.println("  PROBLEM: " + p));
        if (out != null) {
            System.out.println("Report: " + out);
        }
        return r.passed() ? 0 : 4;
    }

    /** Writes a new Ed25519 key pair for signing evidence. The private key never leaves the folder given. */
    private static int keygen(Map<String, String> options) throws Exception {
        Path out = required(options, "--out", false);
        String fingerprint = Signing.generateKeys(out);
        System.out.println("Wrote " + out.resolve("private-key.pem") + " (keep secret; readable only by you) and "
                + out.resolve("public-key.pem") + " (give to auditors).");
        System.out.println("Key fingerprint (SHA-256): " + fingerprint);
        return 0;
    }

    /** Writes evidence.json and evidence.md, and evidence.json.sig when a private key is given. */
    private static int evidence(Map<String, String> options) throws Exception {
        Path src = required(options, "--src");
        Path rulesDir = required(options, "--rules");
        Path checks = required(options, "--checks");
        Path out = required(options, "--out", false);
        Path reports = options.containsKey("--test-reports") ? required(options, "--test-reports") : null;
        Path pit = options.containsKey("--pit-report") ? required(options, "--pit-report") : null;
        Evidence.Inputs in = new Evidence.Inputs(src, rulesDir, checks, reports, pit, options.getOrDefault("--commit", ""),
                options.getOrDefault("--date", LocalDate.now().toString()),
                options.containsKey("--types") ? required(options, "--types") : null);
        Map<String, Object> evidence = Evidence.build(in);
        byte[] json = Json.write(evidence).getBytes(StandardCharsets.UTF_8);
        Files.createDirectories(out);
        Files.write(out.resolve("evidence.json"), json);
        Files.writeString(out.resolve("evidence.md"), Evidence.markdown(evidence), StandardCharsets.UTF_8);
        String keyPem = null;
        if (options.containsKey("--private-key")) {
            keyPem = Files.readString(required(options, "--private-key"));
        } else if (options.containsKey("--private-key-env")) {
            keyPem = System.getenv(options.get("--private-key-env"));
            if (keyPem == null || keyPem.isBlank()) {
                System.out.println("Environment variable " + options.get("--private-key-env") + " is empty: evidence written UNSIGNED.");
                keyPem = null;
            }
        }
        if (keyPem != null) {
            Files.writeString(out.resolve("evidence.json.sig"), Signing.sign(json, keyPem));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) evidence.get("summary");
        System.out.printf("Evidence written to %s (%s): %s rules, %s money methods, %s not covered.%n", out,
                keyPem == null ? "unsigned" : "signed", summary.get("rules"), summary.get("moneyMethods"), summary.get("moneyMethodsNotCovered"));
        return 0;
    }

    /** Checks an evidence file's signature and, if folders are given, that the files still match it. */
    private static int verifyEvidence(Map<String, String> options) throws Exception {
        Path evidence = required(options, "--evidence");
        Path signature = options.containsKey("--signature") ? required(options, "--signature")
                : required(options, "--evidence").resolveSibling(evidence.getFileName() + ".sig");
        if (!Files.isRegularFile(signature)) {
            throw new IllegalArgumentException("No signature file " + signature + " (pass --signature)");
        }
        Path publicKey = required(options, "--public-key");
        Path rulesDir = options.containsKey("--rules") ? required(options, "--rules") : null;
        Path src = options.containsKey("--src") ? required(options, "--src") : null;
        Path checks = options.containsKey("--checks") ? required(options, "--checks") : null;
        EvidenceVerifier.Result r = EvidenceVerifier.verify(Files.readAllBytes(evidence), Files.readString(signature),
                Files.readString(publicKey), src, rulesDir, checks,
                options.containsKey("--types") ? required(options, "--types") : null);
        System.out.println("Signature: " + r.signature().message()
                + (r.signature().valid() ? " (key " + r.signature().keyFingerprint() + ")" : ""));
        if (rulesDir == null) {
            System.out.println("Files: not checked (pass --rules, and --src and --checks, to compare them with the evidence).");
        } else if (r.mismatches().isEmpty()) {
            System.out.println("Files: all " + r.filesChecked() + " match the fingerprints in the evidence.");
        } else {
            System.out.println("Files: " + r.mismatches().size() + " of " + r.filesChecked() + " do NOT match:");
            r.mismatches().forEach(m -> System.out.println("  - " + m));
        }
        System.out.println(r.passed() ? "VERIFIED" : "NOT VERIFIED");
        return r.passed() ? 0 : 5;
    }

    /** Starts the local review screen and keeps running until stopped (Ctrl+C). */
    private static int review(Map<String, String> options) throws Exception {
        Path src = required(options, "--src");
        Path rulesDir = required(options, "--rules");
        String reviewer = options.get("--reviewer");
        if (reviewer == null || reviewer.isBlank()) {
            throw new IllegalArgumentException("Missing --reviewer (your name, as it should appear in the rule files)");
        }
        int port = Integer.parseInt(options.getOrDefault("--port", "8765"));
        ReviewServer server = new ReviewServer(src, rulesDir, reviewer, LocalDate.now().toString(), typesFile(options));
        String address = server.start(port);
        System.out.println("Review screen for " + rulesDir + ", reviewing as " + reviewer.strip() + ":");
        System.out.println("  " + address);
        System.out.println("Only this machine can open it. Answers are written to the rule files. Press Ctrl+C to stop.");
        Thread.currentThread().join();
        return 0;
    }

    private static ChangedLines changedLines(Map<String, String> options) throws Exception {
        String diff = options.get("--diff");
        return diff == null ? null : ChangedLines.parse(Files.readString(Path.of(diff)));
    }

    private static List<MutationReport.Method> mutationMethods(Path src, Path rulesDir) throws Exception {
        return MutationReport.methods(src, rulesDir);
    }

    private static int removeStale(Path out, java.util.Set<Path> keep) throws Exception {
        if (!Files.isDirectory(out)) {
            return 0;
        }
        List<Path> candidates;
        try (var walk = Files.walk(out)) {
            candidates = walk.filter(p -> p.getFileName().toString().endsWith("_RuleCheckTest.java")).sorted().toList();
        }
        int removed = 0;
        for (Path p : candidates) {
            if (keep.contains(p)) {
                continue;
            }
            List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
            if (!lines.isEmpty() && lines.get(0).startsWith(CheckGenerator.MARKER)) {
                Files.delete(p);
                removed++;
            }
        }
        return removed;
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

    static String usage() {
        return """
                RuleKeeper: find money rules in Java code and record how they behave.

                  rulekeeper scan   --src <dir> [--out <dir>]
                  rulekeeper sample --src <dir> --classes <dir> --out <dir> [--max-cases 60]
                             [--types <file>] [--follow-src <dirs>]
                  rulekeeper diff   --baseline <examples dir> --current <examples dir> [--out <file.md>]
                  rulekeeper rules  --src <dir> --classes <dir> --rules <dir> [--max-cases 60]
                             [--types <file>] [--follow-src <dirs>]
                  rulekeeper checks --src <dir> --rules <dir> --out <test source dir> [--types <file>]
                  rulekeeper propose --src <dir> --rules <dir> --proposer <name> [--max-examples 40] [proposer options]
                  rulekeeper review --src <dir> --rules <dir> --reviewer <your name> [--port 8765] [--types <file>]
                  rulekeeper keygen --out <folder>
                  rulekeeper evidence --src <dir> --rules <dir> --checks <test source dir> --out <folder>
                             [--test-reports <dir>] [--pit-report <mutations.xml>] [--commit <id>]
                             [--private-key <file> | --private-key-env <VARIABLE>] [--types <file>]
                  rulekeeper verify-evidence --evidence <evidence.json> --public-key <file> [--signature <file>]
                             [--rules <dir> --src <dir> --checks <dir>] [--types <file>]
                  rulekeeper mutation-targets --src <dir> --rules <dir> [--diff <unified diff>]
                  rulekeeper mutation --src <dir> --rules <dir> --pit-report <mutations.xml> [--diff <unified diff>] [--out <file.md>]

                scan    finds money methods and classifies them (pure, side effects, nondeterministic)
                sample  also runs the pure ones on boundary inputs and records example tables
                diff    compares two recorded runs; exits 1 if any recorded behavior changed
                rules   writes a draft rule file per sampled method; never changes a decided rule
                checks  turns approved and unknown rules into plain JUnit 5 tests; exits 3 if a rule is invalid
                propose asks an AI model you choose to guess a sentence and properties for draft rules;
                        every guess is checked, and nothing is ever approved
                review  opens a local page (127.0.0.1) to answer keep / bug / don't know for each rule;
                        a bug claim needs a second, different person before it unlocks behavior
                keygen  writes an Ed25519 key pair for signing evidence
                evidence  writes evidence.json (signed if a key is given) and a readable evidence.md for auditors
                verify-evidence  checks the signature and that files still match; exits 5 if not verified
                sample and rules run a method only after following it through every project class it reaches; one with a
                        side effect anywhere is not run. --follow-src lists other source folders (other modules) to
                        follow calls into
                --types names a file that says how the project's own value types (such as Money) are built, so that
                        methods using them can run; it is also where a person vouches for code that cannot be followed
                mutation-targets  prints the classes PIT should mutate: rule-covered methods the diff touches
                mutation  reads PIT's report; exits 4 if a touched rule-covered method has checks that notice no change
                """;
    }

    private Main() {
    }
}
