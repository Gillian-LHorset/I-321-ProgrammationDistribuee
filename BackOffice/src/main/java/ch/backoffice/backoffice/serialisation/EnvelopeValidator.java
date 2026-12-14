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
            LogService.warn("enveloppe v" + v + " recue (non signee), ignoree");
            return false;
        }
        if (!estChaineNonVide(env, "sig")) {
            LogService.warn("enveloppe v2 sans signature, ignoree");
            return false;
        }
        String from = env.get("from").getAsString();
        PublicKey cle = PublicKeyStore.cleDe(from);
        if (cle == null) {
            LogService.warn("emetteur sans cle dans pubkeys : " + from);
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
                LogService.warn("signature invalide pour un message de " + from);
                return false;
            }
            return true;
        } catch (Exception e) {
            LogService.warn("verification de signature impossible (" + from + ") : " + e.getMessage());
            return false;
        }
    }

    private static boolean estChaineNonVide(JsonObject o, String champ) {
        return o.has(champ) && o.get(champ).isJsonPrimitive()
                && o.get(champ).getAsJsonPrimitive().isString()
                && !o.get(champ).getAsString().isEmpty();
    }
}
