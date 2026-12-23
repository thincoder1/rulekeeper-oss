package rulekeeper.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import rulekeeper.review.Review.Answer;
import rulekeeper.rules.Rule;
import rulekeeper.rules.RuleFile;
import rulekeeper.types.Project;
import rulekeeper.types.TypesFile;

class ReviewTest {

    private static final String ID = "demo.Fees.wireFee(BigDecimal)";
    private static final String FILE = RuleFile.fileName(ID);

    @TempDir
    Path dir;
    Path src;
    Path rules;
    ReviewServer ana;
    ReviewServer ben;

    private static Rule draft() {
        Map<String, String> one = new LinkedHashMap<>();
        one.put("amount", "1000.00");
        Map<String, String> two = new LinkedHashMap<>();
        two.put("amount", "<script>alert(1)</script>");
        return new Rule(ID, "demo/Fees.java:10", Rule.Status.DRAFT, "Fee is 1% <of> the amount.", Rule.Decision.NONE,
                new Rule.Proposal("model via test", "2026-12-19", List.of("demo/Fees.java:14: fee"), List.of()),
                Rule.Properties.NONE, List.of(new Rule.Example(one, "10.00"), new Rule.Example(two, "throws NumberFormatException: x")));
    }

    @BeforeEach
    void setUp() throws Exception {
        src = dir.resolve("src");
        rules = dir.resolve("rules");
        Files.createDirectories(src.resolve("demo"));
        Files.createDirectories(rules);
        Files.writeString(src.resolve("demo/Fees.java"), """
                package demo;

                import java.math.BigDecimal;
                import java.math.RoundingMode;

                public class Fees {
                    private static final BigDecimal RATE = new BigDecimal("0.01");

                    public BigDecimal wireFee(BigDecimal amount) {
                        return amount.multiply(RATE).setScale(2, RoundingMode.HALF_UP);
                    }
                }
                """);
        RuleFile.write(rules.resolve(FILE), draft().withExamples(draft().source(), draft().examples()));
    }

    @AfterEach
    void tearDown() {
        if (ana != null) {
            ana.stop();
        }
        if (ben != null) {
            ben.stop();
        }
    }

    // ------------------------------------------------------------ decision rules

    @Test
    void keepAndDontKnowLockBehavior() {
        Rule kept = Review.decide(draft(), Answer.KEEP, "Ana", "2026-12-19", "", "Fee is 1%.");
        assertEquals(Rule.Status.APPROVED, kept.status());
        assertEquals("Ana", kept.decision().by());
        assertEquals("Fee is 1%.", kept.sentence());
        assertTrue(kept.locksBehavior());
        assertEquals(Rule.Status.UNKNOWN, Review.decide(draft(), Answer.DONT_KNOW, "Ana", "2026-12-19", "", null).status());
        assertEquals(List.of(), Review.allowed(kept, "Ben"), "approved rules are final in the screen");
    }

    @Test
    void aBugNeedsAReasonAndASecondDifferentPerson() {
        assertThrows(IllegalArgumentException.class, () -> Review.decide(draft(), Answer.BUG, "Ana", "d", " ", null));
        Rule claimed = Review.decide(draft(), Answer.BUG, "Ana", "2026-12-19", "cap missing", null);
        assertTrue(claimed.awaitingSecondApprover());
        assertTrue(claimed.locksBehavior(), "one person's claim keeps behavior locked");

        IllegalArgumentException self = assertThrows(IllegalArgumentException.class,
                () -> Review.decide(claimed, Answer.CONFIRM_BUG, " ana ", "2026-12-20", "", null));
        assertTrue(self.getMessage().contains("second, different person"), self.getMessage());

        Rule confirmed = Review.decide(claimed, Answer.CONFIRM_BUG, "Ben", "2026-12-20", "", null);
        assertEquals("Ben", confirmed.decision().secondApprover());
        assertEquals("2026-12-20", confirmed.decision().secondApprovedAt(), "the confirmation date is recorded");
        assertEquals("2026-12-19", confirmed.decision().at(), "the claim keeps its own date");
        assertEquals("Ana", confirmed.decision().by());
        assertFalse(confirmed.locksBehavior(), "only a confirmed bug unlocks behavior");

        Rule rejected = Review.decide(claimed, Answer.NOT_A_BUG, "Ben", "2026-12-20", "the schedule has no cap", null);
        assertEquals(Rule.Status.UNKNOWN, rejected.status());
        assertTrue(rejected.decision().reason().contains("Bug claim by Ana (cap missing) not confirmed"), rejected.decision().reason());
        assertTrue(rejected.locksBehavior());
    }

    // ------------------------------------------------------------ the screen

    @Test
    void screenShowsTheRuleEscapedAndSavesAnswers() throws Exception {
        ana = new ReviewServer(src, rules, "Ana", "2026-12-19");
        String base = ana.start(0);
        HttpClient http = HttpClient.newHttpClient();

        String index = get(http, base);
        assertTrue(index.contains("Waiting for a decision"), index);
        assertTrue(index.contains("Fee is 1% &lt;of&gt; the amount."), "rule text is escaped");

        String page = get(http, base + "rule?file=" + FILE);
        assertTrue(page.contains("AI guess, not a decision"), page);
        assertTrue(page.contains("&lt;script&gt;alert(1)&lt;/script&gt;"), "example values are escaped");
        assertFalse(page.contains("<script>"), page);
        assertTrue(page.contains("RATE = new BigDecimal"), "the code and class fields are shown");

        HttpResponse<String> claim = post(http, base, form(page, "bug", "cap missing", "Fee is 1%."));
        assertEquals(303, claim.statusCode(), claim.body());
        Rule saved = RuleFile.read(rules.resolve(FILE));
        assertTrue(saved.awaitingSecondApprover());
        assertEquals("Ana", saved.decision().by());

        String own = get(http, base + "rule?file=" + FILE);
        assertTrue(own.contains("You claimed this bug"), own);
        assertFalse(own.contains("name=\"token\""), "no form: the claimant cannot confirm");

        ben = new ReviewServer(src, rules, "Ben", "2026-12-20");
        String benBase = ben.start(0);
        String benPage = get(http, benBase + "rule?file=" + FILE);
        assertTrue(benPage.contains("Confirm bug"), benPage);
        HttpResponse<String> confirm = post(http, benBase, form(benPage, "confirm", "", null));
        assertEquals(303, confirm.statusCode(), confirm.body());
        assertEquals("Ben", RuleFile.read(rules.resolve(FILE)).decision().secondApprover());
    }

    @Test
    void screenShowsAmountsAndChecksAnswersAgainstTheTypesFile() throws Exception {
        Path project = Files.createDirectories(rules.resolveSibling("shop-src"));
        Project.write(project, Project.MONEY);
        Project.write(project, Project.FEES);
        String id = "shop.Fees.cardFee(Money,BigDecimal)";
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put("price.currency", "EUR");
        inputs.put("price.amount", "0");
        inputs.put("rate", "0.02");
        Path file = rules.resolve(RuleFile.fileName(id));
        RuleFile.write(file, new Rule(id, "shop/Fees.java:7", Rule.Status.DRAFT, "", Rule.Decision.NONE, Rule.Proposal.NONE,
                Rule.Properties.NONE, List.of(new Rule.Example(inputs, "EUR 0.30", "0.30"))));
        HttpClient http = HttpClient.newHttpClient();

        ana = new ReviewServer(project, rules, "Ana", "2026-12-23");
        String base = ana.start(0);
        String page = get(http, base + "rule?file=" + file.getFileName());
        HttpResponse<String> refused = post(http, base, form(page, "keep", "", "At least 0.30.", file));
        assertEquals(400, refused.statusCode());
        assertTrue(refused.body().contains("--types"), refused.body());

        ben = new ReviewServer(project, rules, "Ben", "2026-12-23", TypesFile.parse(Project.TYPES, "rulekeeper-types.yaml"));
        base = ben.start(0);
        page = get(http, base + "rule?file=" + file.getFileName());
        assertTrue(page.contains("<th>price.amount</th>") && page.contains("<th>amount of result</th>"), page);
        assertEquals(303, post(http, base, form(page, "keep", "", "At least 0.30.", file)).statusCode());
        assertEquals("0.30", RuleFile.read(file).examples().get(0).amount(), "saving an answer keeps the amounts");
    }

    private static Map<String, String> form(String page, String answer, String reason, String sentence, Path file) {
        Map<String, String> form = form(page, answer, reason, sentence);
        form.put("file", file.getFileName().toString());
        return form;
    }

    @Test
    void refusesFormsFromElsewhereAndStalePages() throws Exception {
        ana = new ReviewServer(src, rules, "Ana", "2026-12-19");
        String base = ana.start(0);
        HttpClient http = HttpClient.newHttpClient();
        String page = get(http, base + "rule?file=" + FILE);

        Map<String, String> forged = form(page, "keep", "", "x");
        forged.put("token", "0000");
        assertEquals(403, post(http, base, forged).statusCode());

        Map<String, String> stale = form(page, "keep", "", "x");
        stale.put("version", "deadbeef");
        assertEquals(409, post(http, base, stale).statusCode());

        Map<String, String> traversal = form(page, "keep", "", "x");
        traversal.put("file", "../../etc/passwd");
        assertEquals(404, post(http, base, traversal).statusCode());

        assertEquals(Rule.Status.DRAFT, RuleFile.read(rules.resolve(FILE)).status(), "nothing was written");

        int port = URI.create(base).getPort();
        try (Socket s = new Socket("127.0.0.1", port)) {
            OutputStream out = s.getOutputStream();
            out.write(("GET / HTTP/1.1\r\nHost: evil.example:" + port + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String status = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII)).readLine();
            assertTrue(status.contains("403"), "a page on another site cannot reach the screen through DNS tricks: " + status);
        }
    }

    // ------------------------------------------------------------ helpers

    private static String get(HttpClient http, String url) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, r.statusCode(), r.body());
        return r.body();
    }

    private static HttpResponse<String> post(HttpClient http, String base, Map<String, String> form) throws Exception {
        String body = form.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return http.send(HttpRequest.newBuilder(URI.create(base + "decide"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, String> form(String page, String answer, String reason, String sentence) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("token", hidden(page, "token"));
        f.put("file", hidden(page, "file"));
        f.put("version", hidden(page, "version"));
        f.put("answer", answer);
        f.put("reason", reason);
        if (sentence != null) {
            f.put("sentence", sentence);
        }
        return f;
    }

    private static String hidden(String page, String name) {
        Matcher m = Pattern.compile("name=\"" + name + "\" value=\"([^\"]*)\"").matcher(page);
        assertTrue(m.find(), "no " + name + " in page");
        return m.group(1);
    }
}
