package ch.backoffice.backoffice.security;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Annuaire local des cles publiques : copie du dossier pubkeys/ du depot UMDD
 * (un fichier &lt;acteur&gt;.pub.pem par acteur). Ce dossier definit le reseau de
 * confiance : un emetteur sans fichier dans pubkeys/ n'est pas authentifie.
 * Chemin via PUBKEYS_DIR (propriete systeme, puis variable d'environnement,
 * defaut "pubkeys").
 */
public final class PublicKeyStore {

    private static final Path DOSSIER = Path.of(
            System.getProperty("PUBKEYS_DIR",
                    System.getenv().getOrDefault("PUBKEYS_DIR", "pubkeys")));

    private static final Map<String, PublicKey> CLES = new ConcurrentHashMap<>();

    private PublicKeyStore() {
    }

    /**
     * @return la cle publique de l'acteur, null si absente du dossier ou
     *         illisible (le fichier peut apparaitre plus tard, apres un git pull)
     */
    public static PublicKey cleDe(String acteur) {
        return CLES.computeIfAbsent(acteur, PublicKeyStore::charger);
    }

    private static PublicKey charger(String acteur) {
        Path fichier = trouverFichier(acteur);
        if (fichier == null) {
            return null;
        }
        try {
            String pem = Files.readString(fichier, StandardCharsets.UTF_8)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(pem);
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (Exception e) {
            System.err.println("Cle publique illisible pour " + acteur + " : " + e.getMessage());
            return null;
        }
    }

    /**
     * Cherche &lt;acteur&gt;.pub.pem dans pubkeys/, sans tenir compte de la casse
     * (le depot contient p.ex. SERV-Time.pub.pem pour l'emetteur "SERV-time").
     */
    private static Path trouverFichier(String acteur) {
        Path exact = DOSSIER.resolve(acteur + ".pub.pem");
        if (Files.exists(exact)) {
            return exact;
        }
        if (!Files.isDirectory(DOSSIER)) {
            return null;
        }
        try (var fichiers = Files.list(DOSSIER)) {
            return fichiers
                    .filter(f -> f.getFileName().toString()
                            .equalsIgnoreCase(acteur + ".pub.pem"))
                    .findFirst().orElse(null);
        } catch (Exception e) {
            return null;
        }
    }
}
