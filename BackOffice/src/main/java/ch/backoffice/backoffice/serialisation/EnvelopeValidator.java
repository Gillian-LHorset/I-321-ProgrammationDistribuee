package ch.backoffice.backoffice.serialisation;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Verifie les champs obligatoires de l'enveloppe UMDD avant tout traitement :
 * v (nombre), id, from, to, ts, type (chaines non vides) et payload (objet).
 * Un message non conforme est ignore sans planter (retour null).
 */
public final class EnvelopeValidator {

    private EnvelopeValidator() {
    }

    /**
     * @return l'enveloppe parsee si tous les champs obligatoires sont presents
     *         et bien types, null sinon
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
            return o;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean estChaineNonVide(JsonObject o, String champ) {
        return o.has(champ) && o.get(champ).isJsonPrimitive()
                && o.get(champ).getAsJsonPrimitive().isString()
                && !o.get(champ).getAsString().isEmpty();
    }
}
