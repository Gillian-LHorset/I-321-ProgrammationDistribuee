package ch.backoffice.backoffice.security;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;

/**
 * Paire RSA jetable pour les tests : cle privee PKCS#8 ecrite dans un dossier
 * temporaire (PRIVATE_KEY_FILE), cle publique publiee dans un faux dossier
 * pubkeys (PUBKEYS_DIR) sous les noms SERV-time, SERV-coop et COM-1522, de
 * sorte que MessageSigner et EnvelopeValidator puissent etre exerces de bout
 * en bout sans toucher a keys/ ni pubkeys/ reels.
 */
public final class TestKeys {

    private static final KeyPair PAIRE = generer();
    private static boolean configure = false;

    private TestKeys() {
    }

    /** Configure les proprietes PRIVATE_KEY_FILE et PUBKEYS_DIR (idempotent). */
    public static synchronized void configurer() {
        if (configure) {
            return;
        }
        try {
            Path dossier = Files.createTempDirectory("bp321-test");
            Path cles = Files.createDirectories(dossier.resolve("keys"));
            Path pubkeys = Files.createDirectories(dossier.resolve("pubkeys"));
            Files.writeString(cles.resolve("private.pem"), pemPrivee(), StandardCharsets.UTF_8);
            String pemPublic = pemPublique();
            Files.writeString(pubkeys.resolve("COM-1522.pub.pem"), pemPublic, StandardCharsets.UTF_8);
            Files.writeString(pubkeys.resolve("SERV-time.pub.pem"), pemPublic, StandardCharsets.UTF_8);
            Files.writeString(pubkeys.resolve("SERV-coop.pub.pem"), pemPublic, StandardCharsets.UTF_8);
            Files.writeString(pubkeys.resolve("SERV-bank.pub.pem"), pemPublic, StandardCharsets.UTF_8);
            System.setProperty("PRIVATE_KEY_FILE", cles.resolve("private.pem").toString());
            System.setProperty("PUBKEYS_DIR", pubkeys.toString());
            configure = true;
        } catch (Exception e) {
            throw new IllegalStateException("Cles de test non creables", e);
        }
    }

    /** Signature de test (meme algorithme que MessageSigner). */
    public static String signer(byte[] donnees) throws Exception {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(PAIRE.getPrivate());
        s.update(donnees);
        return Base64.getEncoder().encodeToString(s.sign());
    }

    public static String pemPrivee() {
        byte[] der = PAIRE.getPrivate().getEncoded();
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8)).encodeToString(der);
        return "-----BEGIN PRIVATE KEY-----\n" + b64 + "\n-----END PRIVATE KEY-----\n";
    }

    public static String pemPublique() {
        byte[] der = PAIRE.getPublic().getEncoded();
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8)).encodeToString(der);
        return "-----BEGIN PUBLIC KEY-----\n" + b64 + "\n-----END PUBLIC KEY-----\n";
    }

    private static KeyPair generer() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            return kpg.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
