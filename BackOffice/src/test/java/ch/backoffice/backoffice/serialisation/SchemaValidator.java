package ch.backoffice.backoffice.serialisation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion.VersionFlag;
import com.networknt.schema.ValidationMessage;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Utilitaire de test : validation contre les contrats UMDD (doc/contracts du
 * depot), copies dans src/test/resources/schemas/umdd. Les $ref relatifs
 * ("specialty", "image"...) sont resolves en inlinant le schema reference.
 */
public final class SchemaValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<String, JsonSchema> SCHEMAS = new ConcurrentHashMap<>();

    private SchemaValidator() {
    }

    /** @return true si l'element valide le contrat UMDD nomme (ex. "bp"). */
    public static boolean estValide(String contrat, JsonObject element) {
        return erreurs(contrat, element).isEmpty();
    }

    public static boolean estValide(String contrat, String json) {
        return erreurs(contrat, json).isEmpty();
    }

    public static Set<ValidationMessage> erreurs(String contrat, JsonObject element) {
        return erreurs(contrat, MAPPER.valueToTree(jackson(element)));
    }

    public static Set<ValidationMessage> erreurs(String contrat, String json) {
        try {
            return erreurs(contrat, MAPPER.readTree(json));
        } catch (IOException e) {
            throw new IllegalArgumentException("JSON illisible", e);
        }
    }

    private static Set<ValidationMessage> erreurs(String contrat, JsonNode node) {
        try {
            return schema(contrat).validate(node);
        } catch (Exception e) {
            throw new IllegalStateException("Validation impossible pour " + contrat, e);
        }
    }

    private static JsonSchema schema(String contrat) {
        return SCHEMAS.computeIfAbsent(contrat, SchemaValidator::charger);
    }

    private static JsonSchema charger(String contrat) {
        try (InputStream in = SchemaValidator.class.getResourceAsStream("/schemas/umdd/" + contrat + ".schema.json")) {
            if (in == null) {
                throw new IllegalStateException("schemas/umdd/" + contrat + ".schema.json introuvable");
            }
            JsonNode racine = inline(MAPPER.readTree(in));
            ((ObjectNode) racine).remove("$id");
            return JsonSchemaFactory.getInstance(VersionFlag.V202012).getSchema(racine);
        } catch (IOException e) {
            throw new IllegalStateException("Contrat " + contrat + " illisible", e);
        }
    }

    /** Remplace recursivement les {"$ref": nom} par le schema du contrat nomme. */
    private static JsonNode inline(JsonNode node) {
        if (node.isObject()) {
            ObjectNode objet = ((ObjectNode) node);
            JsonNode ref = objet.get("$ref");
            if (ref != null && ref.isTextual() && !ref.asText().contains("/")) {
                return inline(refSchema(ref.asText()));
            }
            objet.fieldNames().forEachRemaining(champ -> objet.set(champ, inline(objet.get(champ))));
            return objet;
        }
        if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                ((com.fasterxml.jackson.databind.node.ArrayNode) node).set(i, inline(node.get(i)));
            }
        }
        return node;
    }

    private static JsonNode refSchema(String nom) {
        try (InputStream in = SchemaValidator.class.getResourceAsStream("/schemas/umdd/" + nom + ".schema.json")) {
            if (in == null) {
                throw new IllegalStateException("$ref inconnu : " + nom);
            }
            JsonNode racine = MAPPER.readTree(in);
            // $id/$schema ne sont valides qu'a la racine : retires quand inline
            ObjectNode objet = (ObjectNode) racine;
            objet.remove("$id");
            objet.remove("$schema");
            return inline(objet);
        } catch (IOException e) {
            throw new IllegalStateException("Contrat " + nom + " illisible", e);
        }
    }

    private static JsonNode jackson(JsonElement gson) {
        try {
            return MAPPER.readTree(gson.toString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
