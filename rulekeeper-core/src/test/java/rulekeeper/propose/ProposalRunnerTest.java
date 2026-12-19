package rulekeeper.propose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import rulekeeper.rules.Rule;
import rulekeeper.rules.RuleFile;
import rulekeeper.scan.MethodFinding;
import rulekeeper.scan.MethodSource;
import rulekeeper.scan.MoneyScanner;

class ProposalRunnerTest {

    private static final String FEES = """
            package demo;

            import java.math.BigDecimal;
            import java.math.RoundingMode;

            public class Fees {
                private static final BigDecimal MIN = new BigDecimal("5.00");
                private static final BigDecimal MAX = new BigDecimal("50.00");

                public BigDecimal wireFee(BigDecimal amount) {
                    if (amount.signum() <= 0) {
                        throw new IllegalArgumentException("amount must be positive");
                    }
                    BigDecimal fee = amount.multiply(new BigDecimal("0.01")).setScale(2, RoundingMode.HALF_UP);
                    return fee.max(MIN).min(MAX);
                }
            }
            """;

    private static final String ID = "demo.Fees.wireFee(BigDecimal)";

    @TempDir
    Path dir;
    Path src;
    Path rules;
    Map<String, MethodFinding> findings;

    @BeforeEach
    void setUp() throws Exception {
        src = dir.resolve("src");
        rules = dir.resolve("rules");
        Files.createDirectories(src.resolve("demo"));
        Files.createDirectories(rules);
        Files.writeString(src.resolve("demo/Fees.java"), FEES);
        findings = new HashMap<>();
        new MoneyScanner().scan(src).forEach(f -> findings.put(f.id(), f));
        List<Rule.Example> examples = List.of(
                example("0", "throws IllegalArgumentException: amount must be positive"),
                example("1.00", "5.00"), example("1000.00", "10.00"), example("9999.99", "50.00"));
        RuleFile.write(rules.resolve(RuleFile.fileName(ID)), new Rule(ID, "demo/Fees.java:10", Rule.Status.DRAFT, "",
                Rule.Decision.NONE, Rule.Proposal.NONE, Rule.Properties.NONE, examples));
    }

    private static Rule.Example example(String amount, String result) {
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put("amount", amount);
        return new Rule.Example(inputs, result);
    }

    /** A proposer that answers with a fixed function and records what it was sent. */
    private static final class FakeProposer implements RuleProposer {

        final List<ProposalRequest> seen = new ArrayList<>();
        final Function<ProposalRequest, Proposal> answer;

        FakeProposer(Function<ProposalRequest, Proposal> answer) {
            this.answer = answer;
        }

        @Override
        public String describe() {
            return "fake proposer";
        }

        @Override
        public Map<String, Proposal> propose(List<ProposalRequest> requests, Path stateDir) {
            seen.addAll(requests);
            Map<String, Proposal> out = new HashMap<>();
            requests.forEach(r -> out.put(r.ruleId(), answer.apply(r)));
            return out;
        }
    }

    @Test
    void sendsOnlyTheMethodItsClassFieldsAndExamples() throws Exception {
        FakeProposer fake = new FakeProposer(r -> Proposal.declined("test"));
        ProposalRunner.run(rules, src, findings, fake, "2026-12-16", 40);
        String prompt = fake.seen.get(0).prompt();
        assertTrue(prompt.contains("10|     public BigDecimal wireFee(BigDecimal amount) {"), prompt);
        assertTrue(prompt.contains("7|     private static final BigDecimal MIN"), prompt);
        assertTrue(prompt.contains("amount=1.00 -> 5.00"), prompt);
        assertTrue(!prompt.contains("import java.math"), "imports and other code are not sent");
    }

    @Test
    void keepsWhatHoldsDropsWhatDoesNotAndNeverChangesTheStatus() throws Exception {
        FakeProposer fake = new FakeProposer(r -> new Proposal(
                "Wire fee is 1% of the amount, rounded half-up to cents, between 5.00 and 50.00.",
                new Rule.Properties("HALF_UP", 2, "5.00", "40.00", true, "amount"),
                List.of(new Proposal.Source(14, "setScale(2, RoundingMode.HALF_UP)"),
                        new Proposal.Source(15, "something that is not there")),
                "model-x", null));
        ProposalRunner.Result result = ProposalRunner.run(rules, src, findings, fake, "2026-12-16", 40);
        assertEquals(List.of(ID), result.proposed());

        Rule rule = RuleFile.read(rules.resolve(RuleFile.fileName(ID)));
        assertEquals(Rule.Status.DRAFT, rule.status());
        assertEquals(Rule.Decision.NONE, rule.decision());
        assertEquals("model-x via fake proposer", rule.proposal().by());
        assertEquals("2026-12-16", rule.proposal().at());
        assertEquals(List.of("demo/Fees.java:14: setScale(2, RoundingMode.HALF_UP)"), rule.proposal().sources());
        assertEquals(new Rule.Properties("HALF_UP", 2, "5.00", "", true, "amount"), rule.properties());
        assertEquals(2, rule.proposal().rejected().size(), rule.proposal().rejected().toString());
        assertTrue(rule.proposal().rejected().get(0).contains("does not contain"));
        assertTrue(rule.proposal().rejected().get(1).startsWith("maximum \"40.00\": properties.maximum is 40.00"));
    }

    @Test
    void discardsAGuessWithNoRealSource() throws Exception {
        FakeProposer fake = new FakeProposer(r -> new Proposal("Made up.", Rule.Properties.NONE,
                List.of(new Proposal.Source(999, "nothing")), "model-x", null));
        ProposalRunner.Result result = ProposalRunner.run(rules, src, findings, fake, "2026-12-16", 40);
        assertTrue(result.declined().get(0).contains("none of the cited source lines"));
        assertTrue(RuleFile.read(rules.resolve(RuleFile.fileName(ID))).proposal().isEmpty());
    }

    @Test
    void resumesWithoutAskingTwiceAndLeavesDecidedRulesAlone() throws Exception {
        FakeProposer first = new FakeProposer(r -> new Proposal("Fee rule.", Rule.Properties.NONE,
                List.of(new Proposal.Source(15, "fee.max(MIN).min(MAX)")), "m", null));
        ProposalRunner.run(rules, src, findings, first, "2026-12-16", 40);
        FakeProposer second = new FakeProposer(r -> Proposal.declined("should not be asked"));
        ProposalRunner.Result again = ProposalRunner.run(rules, src, findings, second, "2026-12-16", 40);
        assertTrue(second.seen.isEmpty());
        assertEquals(List.of(ID), again.alreadyProposed());

        Path file = rules.resolve(RuleFile.fileName(ID));
        Files.writeString(file, Files.readString(file).replace("status: draft", "status: approved"));
        ProposalRunner.Result decided = ProposalRunner.run(rules, src, findings, second, "2026-12-16", 40);
        assertEquals(List.of(ID), decided.notDraft());
        assertTrue(second.seen.isEmpty());
    }

    @Test
    void includesSameClassHelpersButNothingElse() throws Exception {
        Files.writeString(src.resolve("demo/Loans.java"), """
                package demo;

                import java.math.BigDecimal;
                import java.math.RoundingMode;

                public class Loans {
                    public BigDecimal monthly(BigDecimal principal, int months) {
                        return this.payment(principal, months);
                    }

                    private BigDecimal payment(BigDecimal principal, int periods) {
                        return round(principal.divide(BigDecimal.valueOf(periods), 10, RoundingMode.HALF_UP));
                    }

                    private static BigDecimal round(BigDecimal value) {
                        return value.setScale(2, RoundingMode.HALF_UP);
                    }

                    public BigDecimal unrelated(BigDecimal x) {
                        return x.setScale(2, RoundingMode.DOWN);
                    }
                }
                """);
        MethodFinding monthly = new MoneyScanner().scan(src).stream()
                .filter(f -> f.id().equals("demo.Loans.monthly(BigDecimal,int)")).findFirst().orElseThrow();
        MethodSource source = MethodSource.of(src, monthly);
        assertTrue(source.helpers().startsWith("11|     private BigDecimal payment("), source.helpers());
        assertTrue(source.helpers().contains("15|     private static BigDecimal round("), source.helpers());
        assertTrue(!source.helpers().contains("unrelated"), source.helpers());
        assertTrue(source.quotes(16, "value.setScale(2, RoundingMode.HALF_UP)"), "helper lines can be cited");

        ProposalRequest request = new ProposalRequest("id", "demo/Loans.java", source.method(), source.fields(),
                source.helpers(), List.of("principal", "months"), List.of(), List.of());
        assertTrue(request.prompt().contains("<helper_methods>"), request.prompt());
        assertTrue(!ProposalRunner.request(RuleFile.read(rules.resolve(RuleFile.fileName(ID))), findings.get(ID),
                MethodSource.of(src, findings.get(ID)), 40).prompt().contains("<helper_methods>"),
                "no helper section for a method that calls no same-class method");
    }

    @Test
    void methodSourceChecksCitations() throws Exception {
        MethodSource source = MethodSource.of(src, findings.get(ID));
        assertTrue(source.quotes(15, "  fee.max(MIN).min(MAX) "));
        assertTrue(!source.quotes(15, "fee.min(MAX)"));
        assertTrue(!source.quotes(0, "x"));
        assertTrue(!source.quotes(15, "   "));
    }
}
