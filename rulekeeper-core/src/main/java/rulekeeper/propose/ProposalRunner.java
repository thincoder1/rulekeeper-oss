package rulekeeper.propose;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import rulekeeper.rules.Rule;
import rulekeeper.rules.RuleFile;
import rulekeeper.rules.RuleValidator;
import rulekeeper.scan.MethodFinding;
import rulekeeper.scan.MethodSource;

/**
 * Asks a {@link RuleProposer} to guess a sentence and properties for draft rules, checks every guess,
 * and writes what survives into the rule files.
 *
 * <ul>
 *   <li>Only drafts that have no proposal yet are sent, so running it again resumes where it stopped.</li>
 *   <li>Each rule file is written as soon as its guess is checked; a rule a person decided in the meantime is left alone.</li>
 *   <li>Every cited source line must exist and contain the quoted code. A guess with no such source is discarded.</li>
 *   <li>Each proposed property must hold for every recorded example (and a rounding mode must be in the source);
 *       the ones that do not are dropped and listed under {@code proposal.rejected}.</li>
 *   <li>The status is never changed. A proposal is a guess for a person to decide on.</li>
 * </ul>
 */
public final class ProposalRunner {

    /** Lists hold rule ids, some followed by a reason. */
    public record Result(List<String> proposed, List<String> declined, List<String> alreadyProposed,
                         List<String> notDraft, List<String> methodNotFound) {
    }

    public static Result run(Path rulesDir, Path sourceRoot, Map<String, MethodFinding> findings, RuleProposer proposer,
                             String today, int maxExamples) throws Exception {
        List<String> alreadyProposed = new ArrayList<>();
        List<String> notDraft = new ArrayList<>();
        List<String> notFound = new ArrayList<>();
        Map<String, Path> files = new LinkedHashMap<>();
        Map<String, MethodSource> sources = new LinkedHashMap<>();
        List<ProposalRequest> requests = new ArrayList<>();
        for (Map.Entry<Path, Rule> entry : RuleFile.readAll(rulesDir).entrySet()) {
            Rule rule = entry.getValue();
            MethodFinding finding = findings.get(rule.id());
            if (rule.status() != Rule.Status.DRAFT) {
                notDraft.add(rule.id());
            } else if (!rule.proposal().isEmpty()) {
                alreadyProposed.add(rule.id());
            } else if (finding == null) {
                notFound.add(rule.id());
            } else {
                MethodSource source = MethodSource.of(sourceRoot, finding);
                files.put(rule.id(), entry.getKey());
                sources.put(rule.id(), source);
                requests.add(request(rule, finding, source, maxExamples));
            }
        }
        List<String> proposed = new ArrayList<>();
        List<String> declined = new ArrayList<>();
        if (requests.isEmpty()) {
            return new Result(proposed, declined, alreadyProposed, notDraft, notFound);
        }
        Map<String, Proposal> answers = proposer.propose(requests, rulesDir.resolve(".rulekeeper-propose"));
        for (ProposalRequest request : requests) {
            String id = request.ruleId();
            Proposal answer = answers.get(id);
            if (answer == null) {
                declined.add(id + ": no answer (run the command again to retry)");
                continue;
            }
            if (answer.declined() != null) {
                declined.add(id + ": " + answer.declined());
                continue;
            }
            Path file = files.get(id);
            Rule current = RuleFile.read(file);
            if (current.status() != Rule.Status.DRAFT || !current.proposal().isEmpty()) {
                declined.add(id + ": not written, a person changed the rule while the proposal was running");
                continue;
            }
            String problem = apply(file, current, answer, findings.get(id), sources.get(id), request.sourceFile(),
                    proposer.describe(), today);
            if (problem == null) {
                proposed.add(id);
            } else {
                declined.add(id + ": " + problem);
            }
        }
        return new Result(proposed, declined, alreadyProposed, notDraft, notFound);
    }

    /** Checks one guess and writes the parts that hold. Returns why nothing was written, or null. */
    static String apply(Path file, Rule rule, Proposal answer, MethodFinding finding, MethodSource source,
                        String sourceFile, String proposerName, String today) throws IOException {
        String sentence = answer.sentence() == null ? "" : answer.sentence().strip();
        if (sentence.isEmpty()) {
            return "the proposal has no sentence";
        }
        List<String> rejected = new ArrayList<>();
        List<String> cited = new ArrayList<>();
        for (Proposal.Source s : answer.sources()) {
            if (source.quotes(s.line(), s.quote())) {
                cited.add(sourceFile + ":" + s.line() + ": " + s.quote().strip());
            } else {
                rejected.add("source " + sourceFile + ":" + s.line() + " does not contain \"" + s.quote().strip() + "\"");
            }
        }
        if (cited.isEmpty()) {
            return "discarded: none of the cited source lines could be found in the file";
        }
        Rule.Properties p = answer.properties() == null ? Rule.Properties.NONE : answer.properties();
        Rule.Properties none = Rule.Properties.NONE;
        String rounding = keep(rule, finding, rejected, "rounding \"" + p.rounding() + "\"", !p.rounding().isEmpty(),
                new Rule.Properties(p.rounding(), null, "", "", false, "")) ? p.rounding() : none.rounding();
        Integer scale = keep(rule, finding, rejected, "scale " + p.scale(), p.scale() != null,
                new Rule.Properties("", p.scale(), "", "", false, "")) ? p.scale() : null;
        String minimum = keep(rule, finding, rejected, "minimum \"" + p.minimum() + "\"", !p.minimum().isEmpty(),
                new Rule.Properties("", null, p.minimum(), "", false, "")) ? p.minimum() : "";
        String maximum = keep(rule, finding, rejected, "maximum \"" + p.maximum() + "\"", !p.maximum().isEmpty(),
                new Rule.Properties("", null, "", p.maximum(), false, "")) ? p.maximum() : "";
        boolean neverNegative = keep(rule, finding, rejected, "never-negative", p.neverNegative(),
                new Rule.Properties("", null, "", "", true, "")) && p.neverNegative();
        String neverDecreases = keep(rule, finding, rejected, "never-decreases-in \"" + p.neverDecreasesIn() + "\"",
                !p.neverDecreasesIn().isEmpty(), new Rule.Properties("", null, "", "", false, p.neverDecreasesIn()))
                ? p.neverDecreasesIn() : "";
        String by = (answer.model() == null || answer.model().isBlank() ? "" : answer.model() + " via ") + proposerName;
        Rule updated = rule.withProposal(sentence, new Rule.Proposal(by, today, cited, rejected),
                new Rule.Properties(rounding, scale, minimum, maximum, neverNegative, neverDecreases));
        RuleFile.write(file, updated);
        return null;
    }

    /** True if the property was proposed and holds; otherwise records why it was dropped. */
    private static boolean keep(Rule rule, MethodFinding finding, List<String> rejected, String label, boolean proposed,
                                Rule.Properties only) {
        if (!proposed) {
            return false;
        }
        List<String> problems = RuleValidator.propertyProblems(rule.withProposal(rule.sentence(), rule.proposal(), only),
                finding);
        if (problems.isEmpty()) {
            return true;
        }
        rejected.add(label + ": " + problems.get(0));
        return false;
    }

    static ProposalRequest request(Rule rule, MethodFinding finding, MethodSource source, int maxExamples) {
        List<String> examples = rule.examples().stream().limit(maxExamples)
                .map(e -> e.inputs().entrySet().stream().map(i -> i.getKey() + "=" + i.getValue())
                        .collect(Collectors.joining(", ")) + " -> " + e.result())
                .toList();
        // for declared types the inputs are the parts, such as price.amount
        List<String> params = rule.examples().isEmpty() ? finding.params().stream().map(MethodFinding.Param::name).toList()
                : List.copyOf(rule.examples().get(0).inputs().keySet());
        return new ProposalRequest(rule.id(), finding.sourceFile(), source.method(), source.fields(), source.helpers(), params,
                finding.moneySignals(), examples);
    }

    private ProposalRunner() {
    }
}
