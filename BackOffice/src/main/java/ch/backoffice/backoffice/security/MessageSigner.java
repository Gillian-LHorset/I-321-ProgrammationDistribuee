package ch.backoffice.backoffice.security;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/**
 * Signe les enveloppes v2 avec la cle privee RSA 2048 (PKCS#8 PEM) de la bp.
 * Algorithme UMDD : RSA PKCS#1 v1.5 + SHA-256, signature en base64 standard.
 * La cle privee n'est jamais dans git : chemin via PRIVATE_KEY_FILE
 * (propriete systeme, puis variable d'environnement, defaut E:/I321/private.pem).
 */
public final class MessageSigner {

    private static final Path FICHIER_CLE = Path.of(
            System.getProperty("PRIVATE_KEY_FILE",
                    System.getenv().getOrDefault("PRIVATE_KEY_FILE", "E:/I321/private.pem")));

    private static volatile PrivateKey clePrivee;

    private MessageSigner() {
    }

    /** @return la signature base64 des donnees (SHA-256, PKCS#1 v1.5). */
    public static String signer(byte[] donnees) {
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(cle());
            signature.update(donnees);
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception e) {
            throw new IllegalStateException("Signature de l'enveloppe impossible : " + e.getMessage(), e);
        }
    }

    private static PrivateKey cle() throws Exception {
        PrivateKey cle = clePrivee;
        if (cle != null) {
            return cle;
        }
        synchronized (MessageSigner.class) {
            if (clePrivee == null) {
                String pem = Files.readString(FICHIER_CLE, StandardCharsets.UTF_8)
                        .replace("-----BEGIN PRIVATE KEY-----", "")
                        .replace("-----END PRIVATE KEY-----", "")
                        .replaceAll("\\s", "");
                byte[] der = Base64.getDecoder().decode(pem);
                clePrivee = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            }
            return clePrivee;
        }
    }
}
