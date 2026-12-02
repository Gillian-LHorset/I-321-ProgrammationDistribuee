package ch.backoffice.backoffice.security;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/**
 * Charge la cle publique de la bp au format PEM ("-----BEGIN PUBLIC KEY-----").
 *
 * Le schema UMDD exige du PEM, mais E:\I321\id_ed25519.pub est au format SSH
 * ("ssh-ed25519 AAAA..."). Au premier lancement, si le .pem est absent ou
 * invalide (vide), on tente la conversion :
 *   ssh-keygen -e -m PKCS8 -f "E:\I321\id_ed25519.pub"
 * puis, si ssh-keygen ne produit pas de PEM valide (cas Ed25519 non supporte),
 * une conversion en Java pur (blob SSH -> DER SubjectPublicKeyInfo -> PEM).
 * Le resultat est ecrit dans E:\I321\id_ed25519.pub.pem et memorise.
 *
 * La cle privee n'est jamais lue ni envoyee.
 */
public final class PublicKeyLoader {

    public static final Path CLE_SSH = Path.of("E:/I321/id_ed25519.pub");
    public static final Path CLE_PEM = Path.of("E:/I321/id_ed25519.pub.pem");

    /** Prefix DER SubjectPublicKeyInfo pour une cle publique Ed25519 (RFC 8410). */
    private static final byte[] SPKI_ED25519_PREFIX = hexToBytes("302a300506032b6570032100");

    private static String pemEnMemoire;

    private PublicKeyLoader() {
    }

    /**
     * @return le contenu PEM de la cle publique, sans fins de ligne superflues
     */
    public static synchronized String clePubliquePem() throws IOException {
        if (pemEnMemoire != null) {
            return pemEnMemoire;
        }
        String pem = null;
        if (Files.exists(CLE_PEM)) {
            String lu = normaliser(Files.readString(CLE_PEM, StandardCharsets.UTF_8));
            if (estPemValide(lu)) {
                pem = lu;
            }
        }
        if (pem == null) {
            pem = convertirViaSshKeygen();
            if (!estPemValide(pem)) {
                pem = convertirEnJava();
            }
            if (!estPemValide(pem)) {
                throw new IOException("Conversion de la cle publique en PEM impossible");
            }
            Files.writeString(CLE_PEM, pem + "\n", StandardCharsets.UTF_8);
        }
        pemEnMemoire = pem;
        return pem;
    }

    /** Execute la commande ssh-keygen demandee ; retourne null si elle echoue. */
    private static String convertirViaSshKeygen() {
        try {
            Process p = new ProcessBuilder(
                    "ssh-keygen", "-e", "-m", "PKCS8", "-f", CLE_SSH.toString())
                    .start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                in.transferTo(out);
            }
            if (!p.waitFor(15, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            String s = normaliser(out.toString(StandardCharsets.UTF_8));
            return estPemValide(s) ? s : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Conversion Java pur : "ssh-ed25519 AAAA..." -> PEM SubjectPublicKeyInfo. */
    private static String convertirEnJava() throws IOException {
        String ligne = Files.readString(CLE_SSH, StandardCharsets.UTF_8).trim();
        String base64 = null;
        for (String part : ligne.split("\\s+")) {
            if (part.startsWith("AAA")) {
                base64 = part;
                break;
            }
        }
        if (base64 == null) {
            throw new IOException("Format SSH non reconnu dans " + CLE_SSH);
        }
        byte[] blob = Base64.getDecoder().decode(base64);
        byte[] cle = extraireCleEd25519(blob);

        byte[] der = new byte[SPKI_ED25519_PREFIX.length + cle.length];
        System.arraycopy(SPKI_ED25519_PREFIX, 0, der, 0, SPKI_ED25519_PREFIX.length);
        System.arraycopy(cle, 0, der, SPKI_ED25519_PREFIX.length, cle.length);

        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(der);
        return "-----BEGIN PUBLIC KEY-----\n" + b64 + "\n-----END PUBLIC KEY-----";
    }

    /** Extrait les 32 octets de la cle du blob SSH (string "ssh-ed25519" + string cle). */
    private static byte[] extraireCleEd25519(byte[] blob) throws IOException {
        int pos = 0;
        byte[] algo = lireString(blob, pos);
        pos += 4 + algo.length;
        if (!"ssh-ed25519".equals(new String(algo, StandardCharsets.UTF_8))) {
            throw new IOException("Type de cle SSH inattendu : " + new String(algo, StandardCharsets.UTF_8));
        }
        byte[] cle = lireString(blob, pos);
        if (cle.length != 32) {
            throw new IOException("Cle Ed25519 invalide : " + cle.length + " octets");
        }
        return cle;
    }

    private static byte[] lireString(byte[] blob, int pos) throws IOException {
        if (pos + 4 > blob.length) {
            throw new IOException("Blob SSH tronque");
        }
        int len = ((blob[pos] & 0xFF) << 24) | ((blob[pos + 1] & 0xFF) << 16)
                | ((blob[pos + 2] & 0xFF) << 8) | (blob[pos + 3] & 0xFF);
        if (pos + 4 + len > blob.length) {
            throw new IOException("Blob SSH tronque");
        }
        byte[] s = new byte[len];
        System.arraycopy(blob, pos + 4, s, 0, len);
        return s;
    }

    private static boolean estPemValide(String pem) {
        return pem != null
                && pem.startsWith("-----BEGIN PUBLIC KEY-----")
                && pem.contains("-----END PUBLIC KEY-----");
    }

    /** Uniformise en \n et retire les fins de ligne superflues en fin de fichier. */
    private static String normaliser(String s) {
        if (s == null) {
            return null;
        }
        String n = s.replace("\r\n", "\n").replace('\r', '\n');
        while (n.endsWith("\n")) {
            n = n.substring(0, n.length() - 1);
        }
        return n;
    }

    private static byte[] hexToBytes(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }
}
