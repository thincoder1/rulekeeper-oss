package rulekeeper.evidence;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What an auditor runs: is the evidence signed by the expected key, and do the files in front of them
 * (rule files, the code, the generated checks) still have the fingerprints the evidence recorded?
 */
public final class EvidenceVerifier {

    public record Result(Signing.Check signature, int filesChecked, List<String> mismatches) {
        public boolean passed() {
            return signature.valid() && mismatches.isEmpty();
        }
    }

    /**
     * @param src       source root, or null to skip checking the code's fingerprints
     * @param rulesDir  rule folder, or null to skip checking files at all
     * @param checksDir generated-check folder, or null to skip checking the checks
     */
    public static Result verify(byte[] evidenceJson, String signatureFile, String publicKeyPem,
                                Path src, Path rulesDir, Path checksDir) throws IOException {
        return verify(evidenceJson, signatureFile, publicKeyPem, src, rulesDir, checksDir, null);
    }

    /** @param typesFile the types file, or null to skip checking its fingerprint */
    @SuppressWarnings("unchecked")
    public static Result verify(byte[] evidenceJson, String signatureFile, String publicKeyPem,
                                Path src, Path rulesDir, Path checksDir, Path typesFile) throws IOException {
        Signing.Check signature = Signing.verify(evidenceJson, signatureFile, publicKeyPem);
        List<String> mismatches = new ArrayList<>();
        int checked = 0;
        if (rulesDir != null) {
            Map<String, Object> evidence = (Map<String, Object>) Json.parse(new String(evidenceJson, StandardCharsets.UTF_8));
            if (!Evidence.FORMAT.equals(evidence.get("format"))) {
                mismatches.add("not a " + Evidence.FORMAT + " file");
                return new Result(signature, 0, mismatches);
            }
            for (Object o : (List<Object>) evidence.get("rules")) {
                Map<String, Object> rule = (Map<String, Object>) o;
                String id = (String) rule.get("id");
                checked += compare(id, "rule file", rulesDir, (String) rule.get("ruleFile"), (String) rule.get("ruleFileSha256"), mismatches);
                if (src != null && rule.get("sourceFile") != null) {
                    checked += compare(id, "code", src, (String) rule.get("sourceFile"), (String) rule.get("sourceFileSha256"), mismatches);
                }
                Map<String, Object> check = (Map<String, Object>) rule.get("check");
                if (checksDir != null && check != null && check.get("file") != null) {
                    checked += compare(id, "generated check", checksDir, (String) check.get("file"), (String) check.get("sha256"), mismatches);
                }
            }
            Map<String, Object> declared = (Map<String, Object>) evidence.get("declaredTypes");
            if (typesFile != null) {
                if (declared == null) {
                    mismatches.add("the evidence names no types file, but " + typesFile.getFileName() + " was given");
                } else {
                    checked += compare("declared types", "types file", typesFile.toAbsolutePath().getParent(),
                            typesFile.getFileName().toString(), (String) declared.get("fileSha256"), mismatches);
                }
            }
            if (declared != null && src != null) {
                for (Object o : (List<Object>) declared.get("types")) {
                    Map<String, Object> type = (Map<String, Object>) o;
                    if (type.get("sourceFile") != null) {
                        checked += compare((String) type.get("type"), "code", src, (String) type.get("sourceFile"),
                                (String) type.get("sourceFileSha256"), mismatches);
                    }
                }
            }
        }
        return new Result(signature, checked, mismatches);
    }

    private static int compare(String id, String what, Path dir, String relative, String expected, List<String> mismatches) throws IOException {
        Path file = dir.resolve(relative).normalize();
        if (!file.startsWith(dir.normalize())) {
            mismatches.add(id + ": " + what + " path " + relative + " leaves its folder; refused");
            return 1;
        }
        if (!Files.isRegularFile(file)) {
            mismatches.add(id + ": " + what + " " + relative + " is missing");
            return 1;
        }
        String actual = Evidence.sha256(file);
        if (expected == null || !expected.equals(actual)) {
            mismatches.add(id + ": " + what + " " + relative + " differs from the evidence (recorded "
                    + (expected == null ? "no fingerprint" : expected.substring(0, 12) + "...") + ", now " + actual.substring(0, 12) + "...)");
        }
        return 1;
    }

    private EvidenceVerifier() {
    }
}
