package rulekeeper.rules;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import rulekeeper.sample.ExampleTable;

/**
 * Turns freshly recorded example tables into draft rule files.
 *
 * <p>A rule a person has already decided (approved, unknown or bug) is never touched: changing its
 * examples is exactly what the generated check exists to catch. Drafts are refreshed with the latest
 * recording, keeping any sentence or properties already written into them.
 */
public final class RuleDrafter {

    /** What happened to each rule file. Lists hold rule ids. */
    public record Result(List<String> created, List<String> refreshed, List<String> decidedUntouched,
                         List<String> notSampled, List<String> noLongerFound) {
    }

    public static Result draft(Path rulesDir, List<ExampleTable> tables) throws IOException {
        Files.createDirectories(rulesDir);
        Map<String, Map.Entry<Path, Rule>> existing = new LinkedHashMap<>();
        for (Map.Entry<Path, Rule> e : RuleFile.readAll(rulesDir).entrySet()) {
            existing.put(e.getValue().id(), e);
        }
        List<String> created = new ArrayList<>();
        List<String> refreshed = new ArrayList<>();
        List<String> decided = new ArrayList<>();
        List<String> notSampled = new ArrayList<>();
        List<String> gone = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ExampleTable table : tables) {
            String id = table.finding().id();
            seen.add(id);
            if (!table.sampled()) {
                // an earlier run may have recorded a rule for a method that is no longer run: a person must know
                (existing.containsKey(id) ? gone : notSampled).add(id + ": " + table.skipReason());
                continue;
            }
            String source = table.finding().sourceFile() + ":" + table.finding().line();
            List<Rule.Example> examples = examples(table);
            Map.Entry<Path, Rule> old = existing.get(id);
            if (old == null) {
                Rule rule = new Rule(id, source, Rule.Status.DRAFT, "", Rule.Decision.NONE, Rule.Proposal.NONE,
                        Rule.Properties.NONE, examples);
                RuleFile.write(rulesDir.resolve(RuleFile.fileName(id)), rule);
                created.add(id);
            } else if (old.getValue().status() == Rule.Status.DRAFT) {
                RuleFile.write(old.getKey(), old.getValue().withExamples(source, examples));
                refreshed.add(id);
            } else {
                decided.add(id);
            }
        }
        existing.keySet().stream().filter(id -> !seen.contains(id)).forEach(id -> gone.add(id + ": method not found"));
        return new Result(created, refreshed, decided, notSampled, gone);
    }

    static List<Rule.Example> examples(ExampleTable table) {
        List<Rule.Example> examples = new ArrayList<>();
        int params = table.headers().size() - 1;
        for (int r = 0; r < table.rows().size(); r++) {
            List<String> row = table.rows().get(r);
            Map<String, String> inputs = new LinkedHashMap<>();
            for (int i = 0; i < params; i++) {
                inputs.put(table.headers().get(i), row.get(i));
            }
            examples.add(new Rule.Example(inputs, row.get(params), table.amounts().isEmpty() ? "" : table.amounts().get(r)));
        }
        return examples;
    }

    private RuleDrafter() {
    }
}
