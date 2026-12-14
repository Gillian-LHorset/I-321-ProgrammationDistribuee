package ch.backoffice.backoffice.security;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/**
 * JSON canonique (RFC 8785) d'un element Gson, tel que requis par le contrat
 * UMDD pour la signature des enveloppes v2 : cles triees (ordre des codes de
 * caracteres UTF-16), aucun espace, seuls " \\ et les caracteres de controle
 * sont echappes, entiers sans ".0", encodage UTF-8.
 */
public final class JsonCanonicalizer {

    private JsonCanonicalizer() {
    }

    /** @return la forme canonique de l'element, encodee en UTF-8. */
    public static byte[] canonicaliser(JsonElement element) {
        return serialiser(element).getBytes(StandardCharsets.UTF_8);
    }

    /** @return la forme canonique de l'element, sous forme de chaine. */
    public static String serialiser(JsonElement element) {
        StringBuilder sb = new StringBuilder();
        ecrire(element, sb);
        return sb.toString();
    }

    private static void ecrire(JsonElement element, StringBuilder sb) {
        if (element == null || element.isJsonNull()) {
            sb.append("null");
        } else if (element.isJsonPrimitive()) {
            ecrirePrimitive(element.getAsJsonPrimitive(), sb);
        } else if (element.isJsonArray()) {
            JsonArray array = element.getAsJsonArray();
            sb.append('[');
            for (int i = 0; i < array.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                ecrire(array.get(i), sb);
            }
            sb.append(']');
        } else {
            // TreeMap : ordre naturel des String = ordre des codes UTF-16 (RFC 8785)
            Map<String, JsonElement> triees = new TreeMap<>();
            for (Map.Entry<String, JsonElement> entree : element.getAsJsonObject().entrySet()) {
                triees.put(entree.getKey(), entree.getValue());
            }
            sb.append('{');
            boolean premier = true;
            for (Map.Entry<String, JsonElement> entree : triees.entrySet()) {
                if (!premier) {
                    sb.append(',');
                }
                premier = false;
                ecrireChaine(entree.getKey(), sb).append(':');
                ecrire(entree.getValue(), sb);
            }
            sb.append('}');
        }
    }

    private static void ecrirePrimitive(JsonPrimitive p, StringBuilder sb) {
        if (p.isBoolean()) {
            sb.append(p.getAsBoolean());
        } else if (p.isNumber()) {
            // comme en JavaScript : 325 et pas 325.0, 1.5 reste 1.5
            BigDecimal nb = new BigDecimal(p.getAsString()).stripTrailingZeros();
            if (nb.scale() <= 0) {
                sb.append(nb.toBigInteger());
            } else {
                sb.append(nb.toPlainString());
            }
        } else {
            ecrireChaine(p.getAsString(), sb);
        }
    }

    private static StringBuilder ecrireChaine(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"');
    }
}
