package rulekeeper.evidence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import rulekeeper.rules.CheckGenerator;
import rulekeeper.rules.Rule;
import rulekeeper.rules.RuleFile;
import rulekeeper.scan.MoneyScanner;

class EvidenceTest {

    private static final String ID = "demo.Fees.wireFee(BigDecimal)";

    @TempDir
    Path dir;
    Path src;
    Path rules;
    Path checks;
    Path reports;

    @BeforeEach
    void setUp() throws Exception {
        src = dir.resolve("src");
        rules = dir.resolve("rules");
        checks = dir.resolve("checks");
        reports = dir.resolve("reports");
        Files.createDirectories(src.resolve("demo"));
        Files.createDirectories(rules);
        Files.createDirectories(reports);
        Files.writeString(src.resolve("demo/Fees.java"), """
                package demo;

                import java.math.BigDecimal;
                import java.math.RoundingMode;
                import java.time.LocalDate;

                public class Fees {
                    public BigDecimal wireFee(BigDecimal amount) {
                        return amount.multiply(new BigDecimal("0.01")).setScale(2, RoundingMode.HALF_UP);
                    }

                    public BigDecimal todaysFee(BigDecimal amount) {
                        return LocalDate.now().getDayOfMonth() == 1 ? BigDecimal.ZERO : amount.setScale(2, RoundingMode.HALF_UP);
                    }
                }
                """);
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put("amount", "1000.00");
        Rule rule = new Rule(ID, "demo/Fees.java:8", Rule.Status.APPROVED, "The wire fee is 1%.",
                new Rule.Decision("Ana", "2026-12-19", "matches the schedule", "", ""),
                new Rule.Proposal("model via test", "2026-12-18", List.of(), List.of()), Rule.Properties.NONE,
                List.of(new Rule.Example(inputs, "10.00")));
        RuleFile.write(rules.resolve(RuleFile.fileName(ID)), rule);
        CheckGenerator.Generated g = CheckGenerator.generate(rule, RuleFile.fileName(ID),
                new MoneyScanner().scan(src).stream().filter(f -> f.id().equals(ID)).findFirst().orElseThrow());
        Files.createDirectories(checks.resolve(g.relativePath()).getParent());
        Files.writeString(checks.resolve(g.relativePath()), g.source());
        Files.writeString(reports.resolve("TEST-demo.Fees_wireFee_BigDecimal_RuleCheckTest.xml"),
                "<?xml version=\"1.0\"?><testsuite name=\"x\" tests=\"3\" failures=\"0\" errors=\"0\" skipped=\"0\" time=\"0.1\"></testsuite>");
    }

    private Evidence.Inputs inputs() {
        return new Evidence.Inputs(src, rules, checks, reports, null, "abc123", "2026-12-19");
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordsDecisionsFingerprintsTestsAndWhatIsNotCovered() throws Exception {
        Map<String, Object> e = Evidence.build(inputs());
        String json = Json.write(e);
        assertEquals(json, Json.write(Evidence.build(inputs())), "same inputs, same bytes");
        assertEquals(e, Json.parse(json), "the JSON reads back to the same value");

        Map<String, Object> rule = (Map<String, Object>) ((List<Object>) e.get("rules")).get(0);
        assertEquals("approved", rule.get("state"));
        assertEquals("Ana", ((Map<String, Object>) rule.get("decision")).get("by"));
        assertEquals("model via test on 2026-12-18", rule.get("proposedBy"));
        assertEquals(Evidence.sha256(rules.resolve(RuleFile.fileName(ID))), rule.get("ruleFileSha256"));
        Map<String, Object> check = (Map<String, Object>) rule.get("check");
        assertEquals(Boolean.TRUE, check.get("upToDate"));
        assertEquals(3L, ((Map<String, Object>) check.get("testResults")).get("tests"));

        List<Object> notCovered = (List<Object>) e.get("notCovered");
        assertEquals(1, notCovered.size());
        Map<String, Object> item = (Map<String, Object>) notCovered.get(0);
        assertEquals("demo.Fees.todaysFee(BigDecimal)", item.get("method"));
        assertTrue(((String) item.get("reason")).startsWith("not run"), item.toString());
        assertFalse(((List<Object>) e.get("limits")).isEmpty());

        String md = Evidence.markdown(e);
        assertTrue(md.contains("| `" + ID + "` | approved | Ana (2026-12-19) | up to date | 3 run, 0 failed |"), md);
    }

    @Test
    @SuppressWarnings("unchecked")
    void saysWhenACheckIsStaleOrMissing() throws Exception {
        Path check = Files.walk(checks).filter(Files::isRegularFile).findFirst().orElseThrow();
        Files.writeString(check, Files.readString(check) + "// edited by hand\n");
        Map<String, Object> rule = (Map<String, Object>) ((List<Object>) Evidence.build(inputs()).get("rules")).get(0);
        assertEquals(Boolean.FALSE, ((Map<String, Object>) rule.get("check")).get("upToDate"));
        Files.delete(check);
        rule = (Map<String, Object>) ((List<Object>) Evidence.build(inputs()).get("rules")).get(0);
        assertNull(((Map<String, Object>) rule.get("check")).get("sha256"));
    }

    @Test
    void signsAndVerifiesAndCatchesTampering() throws Exception {
        String fingerprint = Signing.generateKeys(dir.resolve("keys"));
        assertEquals(fingerprint, Signing.fingerprintOfPem(Files.readString(dir.resolve("keys/public-key.pem"))));
        if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
            assertEquals(java.util.Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                    Files.getPosixFilePermissions(dir.resolve("keys/private-key.pem")));
        }
        assertThrows(IOException.class, () -> Signing.generateKeys(dir.resolve("keys")), "never overwrites keys");

        byte[] json = Json.write(Evidence.build(inputs())).getBytes(StandardCharsets.UTF_8);
        String signature = Signing.sign(json, Files.readString(dir.resolve("keys/private-key.pem")));
        assertTrue(signature.contains("key-sha256: " + fingerprint), signature);
        String publicKey = Files.readString(dir.resolve("keys/public-key.pem"));

        EvidenceVerifier.Result ok = EvidenceVerifier.verify(json, signature, publicKey, src, rules, checks);
        assertTrue(ok.passed(), ok.toString());
        assertEquals(3, ok.filesChecked(), "rule file, code and generated check");

        byte[] edited = new String(json, StandardCharsets.UTF_8).replace("\"Ana\"", "\"Eve\"").getBytes(StandardCharsets.UTF_8);
        assertFalse(EvidenceVerifier.verify(edited, signature, publicKey, null, null, null).passed());

        Files.writeString(src.resolve("demo/Fees.java"), Files.readString(src.resolve("demo/Fees.java")).replace("0.01", "0.02"));
        EvidenceVerifier.Result changed = EvidenceVerifier.verify(json, signature, publicKey, src, rules, checks);
        assertTrue(changed.signature().valid());
        assertEquals(1, changed.mismatches().size(), changed.mismatches().toString());
        assertTrue(changed.mismatches().get(0).contains("code demo/Fees.java differs"), changed.mismatches().toString());

        Signing.generateKeys(dir.resolve("other"));
        Signing.Check wrongKey = Signing.verify(json, signature, Files.readString(dir.resolve("other/public-key.pem")));
        assertFalse(wrongKey.valid());
        assertTrue(wrongKey.message().contains("different key"), wrongKey.message());
    }

    @Test
    void refusesPathsThatLeaveTheirFolder() throws Exception {
        Signing.generateKeys(dir.resolve("keys"));
        String evil = Json.write(Map.of("format", Evidence.FORMAT, "rules",
                List.of(Map.of("id", "x", "ruleFile", "../../etc/passwd", "ruleFileSha256", "00"))));
        byte[] bytes = evil.getBytes(StandardCharsets.UTF_8);
        String sig = Signing.sign(bytes, Files.readString(dir.resolve("keys/private-key.pem")));
        EvidenceVerifier.Result r = EvidenceVerifier.verify(bytes, sig, Files.readString(dir.resolve("keys/public-key.pem")), null, rules, null);
        assertTrue(r.mismatches().get(0).contains("leaves its folder"), r.mismatches().toString());
    }

    @Test
    void jsonIsStrict() {
        assertEquals(Map.of("a", List.of(1L, "x\n\"y\"", true)), Json.parse("{\"a\": [1, \"x\\n\\\"y\\\"\", true]}"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\": 1, \"a\": 2}"), "duplicate keys");
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\": 1} trailing"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\": 1.5}"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[\"unterminated]"));
    }
}
