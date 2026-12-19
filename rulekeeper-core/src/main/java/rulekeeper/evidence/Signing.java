package rulekeeper.evidence;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ed25519 signatures with the JDK's own implementation: no library, no outside service. The customer
 * keeps the private key (a file or a CI secret); anyone with the public key can check a signature.
 *
 * <p>Keys are standard PEM files (PKCS#8 private, X.509 public), so OpenSSL can read them too. A
 * signature file is plain text naming the algorithm, the public key's fingerprint and the signature.
 */
public final class Signing {

    public static final String SIGNATURE_FORMAT = "rulekeeper-signature/1";

    /** Writes a new key pair: {@code private-key.pem} (owner-only where the file system allows) and {@code public-key.pem}. */
    public static String generateKeys(Path dir) throws IOException, GeneralSecurityException {
        Files.createDirectories(dir);
        Path privateFile = dir.resolve("private-key.pem");
        Path publicFile = dir.resolve("public-key.pem");
        if (Files.exists(privateFile) || Files.exists(publicFile)) {
            throw new IOException("Keys already exist in " + dir + "; refusing to overwrite them");
        }
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Files.createFile(privateFile);
        try {
            Files.setPosixFilePermissions(privateFile, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException notPosix) {
            // Windows: rely on the folder's permissions
        }
        // The fingerprint line lets a signer name its key without the public key at hand; PEM readers ignore it.
        Files.writeString(privateFile, "key-sha256: " + fingerprint(pair.getPublic()) + "\n"
                + pem("PRIVATE KEY", pair.getPrivate().getEncoded()));
        Files.writeString(publicFile, pem("PUBLIC KEY", pair.getPublic().getEncoded()));
        return fingerprint(pair.getPublic());
    }

    /** Signs {@code data} and returns the text of a signature file. */
    public static String sign(byte[] data, String privateKeyPem) throws GeneralSecurityException {
        PrivateKey key = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(unpem("PRIVATE KEY", privateKeyPem)));
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(key);
        s.update(data);
        byte[] signature = s.sign();
        return SIGNATURE_FORMAT + "\nalgorithm: Ed25519\nkey-sha256: " + fingerprintLine(privateKeyPem)
                + "\nsignature: " + Base64.getEncoder().encodeToString(signature) + "\n";
    }

    /** What checking a signature found. */
    public record Check(boolean valid, String keyFingerprint, String message) {
    }

    /** Checks a signature file against {@code data} and a public key. */
    public static Check verify(byte[] data, String signatureFile, String publicKeyPem) {
        try {
            Map<String, String> fields = new LinkedHashMap<>();
            String[] lines = signatureFile.strip().split("\n");
            if (lines.length == 0 || !lines[0].strip().equals(SIGNATURE_FORMAT)) {
                return new Check(false, "", "not a RuleKeeper signature file");
            }
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    fields.put(lines[i].substring(0, colon).strip(), lines[i].substring(colon + 1).strip());
                }
            }
            if (!"Ed25519".equals(fields.get("algorithm"))) {
                return new Check(false, "", "unsupported algorithm " + fields.get("algorithm"));
            }
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(unpem("PUBLIC KEY", publicKeyPem)));
            String fp = fingerprint(key);
            String named = fields.getOrDefault("key-sha256", "");
            if (!named.isEmpty() && !named.equals("unknown") && !fp.equals(named)) {
                return new Check(false, fp, "signed with a different key (" + fields.get("key-sha256") + ") than the public key given (" + fp + ")");
            }
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(key);
            s.update(data);
            boolean ok = s.verify(Base64.getDecoder().decode(fields.getOrDefault("signature", "")));
            return new Check(ok, fp, ok ? "signature valid" : "signature does NOT match: the file was changed after signing, or signed with another key");
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return new Check(false, "", "cannot check signature: " + e.getMessage());
        }
    }

    /** SHA-256 of the public key's standard encoding, in hex: names a key without revealing anything secret. */
    public static String fingerprint(PublicKey key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The {@code key-sha256:} line that keygen writes above a private key, or "unknown" for keys made elsewhere. */
    private static String fingerprintLine(String privateKeyPem) {
        for (String line : privateKeyPem.split("\n")) {
            if (line.startsWith("key-sha256:")) {
                return line.substring("key-sha256:".length()).strip();
            }
        }
        return "unknown";
    }

    public static String fingerprintOfPem(String publicKeyPem) throws GeneralSecurityException {
        return fingerprint(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(unpem("PUBLIC KEY", publicKeyPem))));
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    private static byte[] unpem(String type, String pem) {
        String begin = "-----BEGIN " + type + "-----";
        String end = "-----END " + type + "-----";
        int b = pem.indexOf(begin);
        int e = pem.indexOf(end);
        if (b < 0 || e < b) {
            throw new IllegalArgumentException("expected a PEM file containing " + begin);
        }
        return Base64.getMimeDecoder().decode(pem.substring(b + begin.length(), e));
    }

    private Signing() {
    }
}
