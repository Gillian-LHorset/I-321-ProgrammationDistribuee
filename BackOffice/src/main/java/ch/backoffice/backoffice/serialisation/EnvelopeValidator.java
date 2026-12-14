package ch.backoffice.backoffice.serialisation;

import ch.backoffice.backoffice.log.LogService;
import ch.backoffice.backoffice.security.JsonCanonicalizer;
import ch.backoffice.backoffice.security.PublicKeyStore;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;

/**
 * Verifie une enveloppe UMDD avant tout traitement :
 * - champs obligatoires presents et bien types (v, id, from, to, ts, type, payload) ;
 * - v2 uniquement : signature (sig) obligatoire, verifiee avec la cle publique
 *   de l'emetteur (pubkeys/&lt;from&gt;.pub.pem), RSA PKCS#1 v1.5 SHA-256 sur
 *   l'enveloppe canonique sans sig.
 * Une enveloppe non conforme ou dont la signature ne peut pas etre validee
 * (v1, sig absente ou fausse, emetteur sans cle dans pubkeys/) est ignoree :
 * son contenu n'est jamais traite (retour null).
 */
public final class EnvelopeValidator {

    /** Dernier avertissement emis par cle (throttle 60 s : le topic time
     *  transporte des enveloppes v1 a chaque seconde pendant la transition). */
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> DERNIERS_WARNS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long THROTTLE_MS = 60000;

    private EnvelopeValidator() {
    }

    /**
     * @return l'enveloppe parsee si tous les champs obligatoires sont presents
     *         et la signature validee, null sinon
     */
    public static JsonObject valider(String json) {
        if (json == null) {
            return null;
        }
        try {
            JsonElement el = JsonParser.parseString(json);
            if (!el.isJsonObject()) {
                return null;
            }
            JsonObject o = el.getAsJsonObject();
            if (!o.has("v") || !o.get("v").isJsonPrimitive()
                    || !o.get("v").getAsJsonPrimitive().isNumber()) {
                return null;
            }
            if (!estChaineNonVide(o, "id") || !estChaineNonVide(o, "from")
                    || !estChaineNonVide(o, "to") || !estChaineNonVide(o, "ts")
                    || !estChaineNonVide(o, "type")) {
                return null;
            }
            if (!o.has("payload") || !o.get("payload").isJsonObject()) {
                return null;
            }
            if (!signatureValide(o)) {
                return null;
            }
            return o;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean signatureValide(JsonObject env) {
        int v = env.get("v").getAsInt();
        if (v != 2) {
            // v1 n'est jamais signee : contenu non traite, conforme au protocole
            // de transition ; on evite de loguer une ligne par seconde
            avertirThrottle("v1:" + env.get("from").getAsString(),
                    "enveloppe v1 (non signee) recue de " + env.get("from").getAsString()
                            + " : contenu non traite");
            return false;
        }
        if (!estChaineNonVide(env, "sig")) {
            avertirThrottle("nosig:" + env.get("from").getAsString(),
                    "enveloppe v2 sans signature, ignoree (from=" + env.get("from").getAsString() + ")");
            return false;
        }
        String from = env.get("from").getAsString();
        PublicKey cle = PublicKeyStore.cleDe(from);
        if (cle == null) {
            avertirThrottle("nocle:" + from,
                    "emetteur sans cle dans pubkeys : " + from);
            return false;
        }
        try {
            JsonObject sansSig = env.deepCopy();
            sansSig.remove("sig");
            byte[] donnees = JsonCanonicalizer.canonicaliser(sansSig);
            byte[] sig = Base64.getDecoder().decode(env.get("sig").getAsString());
            Signature verif = Signature.getInstance("SHA256withRSA");
            verif.initVerify(cle);
            verif.update(donnees);
            if (!verif.verify(sig)) {
                avertirThrottle("fausse:" + from, "signature invalide pour un message de " + from);
                return false;
            }
            return true;
        } catch (Exception e) {
            avertirThrottle("erreur:" + from,
                    "verification de signature impossible (" + from + ") : " + e.getMessage());
            return false;
        }
    }

    /** Logue au plus une fois par minute par cle (sinon spam sur topic time). */
    private static void avertirThrottle(String cle, String message) {
        long maintenant = System.currentTimeMillis();
        Long precedent = DERNIERS_WARNS.get(cle);
        if (precedent == null || maintenant - precedent >= THROTTLE_MS) {
            DERNIERS_WARNS.put(cle, maintenant);
            LogService.warn(message);
            System.err.println("[securite] " + message);
        }
    }

    private static boolean estChaineNonVide(JsonObject o, String champ) {
        return o.has(champ) && o.get(champ).isJsonPrimitive()
                && o.get(champ).getAsJsonPrimitive().isString()
                && !o.get(champ).getAsString().isEmpty();
    }
}
