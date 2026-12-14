package ch.backoffice.backoffice.coop;

import ch.backoffice.backoffice.security.JsonCanonicalizer;
import ch.backoffice.backoffice.security.TestKeys;
import ch.backoffice.backoffice.serialisation.EnvelopeValidator;
import ch.backoffice.backoffice.serialisation.SchemaValidator;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests hors-ligne de CoopService : construction de la bp / des commandes v2
 * signees (validation contre les schemas UMDD) et filtrage des messages recus.
 * Les cles (privee de test + pubkeys) sont fournies par TestKeys.
 */
class CoopServiceTest {

    private static final String LOGO = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==";
    private static final String PICTURE = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==";

    private static String defaultJson(Long price) {
        JsonObject sp = new JsonObject();
        sp.addProperty("Id", "PROD-1522");
        sp.addProperty("Name", "Macaron ON Cascade");
        sp.addProperty("Picture", PICTURE);
        if (price != null) {
            sp.addProperty("Price", price);
        }
        JsonObject root = new JsonObject();
        root.addProperty("Id", "COM-1522");
        root.addProperty("Name", "Au MontSQL");
        root.addProperty("Logo", LOGO);
        root.add("Special", sp);
        return root.toString();
    }

    @BeforeAll
    static void clesDeTest() {
        TestKeys.configurer();
    }

    private static JsonObject donnees() {
        CoopService.initialiser(defaultJson(2550L));
        return CoopService.construireBp();
    }

    @Test
    void bpConstruiteValideLeSchemaBp() {
        JsonObject bpJson = donnees();

        assertTrue(SchemaValidator.estValide("bp", bpJson),
                "la bp doit valider bp.schema.json : " + SchemaValidator.erreurs("bp", bpJson));
        assertEquals("COM-1522", bpJson.get("Id").getAsString());
        assertEquals("Au MontSQL", bpJson.get("Name").getAsString());
        assertEquals(LOGO, bpJson.get("Logo").getAsString());
        // la cle publique ne fait plus partie de la fiche register
        assertFalse(bpJson.has("PublicKey"), "bp.schema.json ne contient plus la cle publique");

        JsonObject special = bpJson.getAsJsonObject("Special");
        assertTrue(SchemaValidator.estValide("specialty", special));
        assertEquals("PROD-1522", special.get("Id").getAsString());
        assertEquals("Macaron ON Cascade", special.get("Name").getAsString());
        assertEquals(PICTURE, special.get("Picture").getAsString());
        // prix en centimes, entier
        assertTrue(special.get("Price").isJsonPrimitive()
                && special.get("Price").getAsJsonPrimitive().isNumber());
        assertEquals(2550L, special.get("Price").getAsLong());
    }

    @Test
    void specialtySansPrixEstRejeteeParLeContratUmdd() {
        // le contrat UMDD (specialty.schema.json) exige Price : la fiche
        // default.json doit donc toujours fournir un prix
        CoopService.initialiser(defaultJson(null));
        JsonObject special = CoopService.construireBp().getAsJsonObject("Special");
        assertFalse(special.has("Price"));
        assertFalse(SchemaValidator.estValide("specialty", special));
    }

    @Test
    void commandeRegisterValideEnveloppeEtCommand() {
        donnees();
        JsonObject args = new JsonObject();
        args.add("bp", CoopService.construireBp());
        String json = CoopService.construireCommande("register", args);

        assertTrue(SchemaValidator.estValide("envelope", json),
                String.valueOf(SchemaValidator.erreurs("envelope", json)));
        JsonObject env = JsonParser.parseString(json).getAsJsonObject();
        assertEquals(2, env.get("v").getAsInt());
        assertTrue(env.has("sig"), "l'enveloppe v2 doit porter une signature");
        assertDoesNotThrow(() -> UUID.fromString(env.get("id").getAsString()));
        assertEquals("COM-1522", env.get("from").getAsString());
        assertEquals("SERV-coop", env.get("to").getAsString());
        assertDoesNotThrow(() -> Instant.parse(env.get("ts").getAsString()));
        assertEquals("command", env.get("type").getAsString());

        JsonObject payload = env.getAsJsonObject("payload");
        assertTrue(SchemaValidator.estValide("command", payload));
        assertEquals("register", payload.get("command").getAsString());
        assertEquals("pending", payload.get("status").getAsString());
        assertTrue(SchemaValidator.estValide("bp", payload.getAsJsonObject("args").getAsJsonObject("bp")));
    }

    @Test
    void enveloppeEnvoyeePasseLaValidationDeReception() {
        donnees();
        JsonObject args = new JsonObject();
        args.addProperty("status", "open");
        String json = CoopService.construireCommande("setStatus", args);
        assertNotNull(EnvelopeValidator.valider(json),
                "une enveloppe v2 emise par la bp doit etre acceptee par EnvelopeValidator");
    }

    @Test
    void enveloppeModifieeEstRejetee() {
        donnees();
        JsonObject args = new JsonObject();
        args.addProperty("status", "open");
        String json = CoopService.construireCommande("setStatus", args);
        // le contenu signe ne peut pas etre change sans casser la signature
        String falsifie = json.replace("SERV-coop", "SERV-bank");
        assertNull(EnvelopeValidator.valider(falsifie), "le destinataire ne doit pas pouvoir etre change");
    }

    @Test
    void base64NuEstReencodeEnDataUri() {
        assertEquals(LOGO, CoopService.enDataUri(LOGO));
        assertEquals(LOGO, CoopService.enDataUri("iVBORw0KGgoAAAANSUhEUg=="));
    }

    private static String enveloppeTime(JsonObject payload) throws Exception {
        JsonObject env = new JsonObject();
        env.addProperty("v", 2);
        env.addProperty("id", UUID.randomUUID().toString());
        env.addProperty("from", "SERV-time");
        env.addProperty("to", "*");
        env.addProperty("ts", "2026-11-09T09:56:09Z");
        env.addProperty("type", "time");
        env.add("payload", payload);
        env.addProperty("sig", TestKeys.signer(JsonCanonicalizer.canonicaliser(env)));
        return env.toString();
    }

    @Test
    void messageTimeValideEstRemonteAuListener() throws Exception {
        AtomicInteger recu = new AtomicInteger(-1);
        CoopService.setTimeListener(recu::set);

        JsonObject payload = new JsonObject();
        payload.addProperty("timestamp", 1794218169);
        CoopService.onMessageArrived("umddcmid3b/time", enveloppeTime(payload));
        assertEquals(1794218169, recu.get());
    }

    @Test
    void messagesNonConformesSontIgnoresSilencieusement() throws Exception {
        AtomicInteger recu = new AtomicInteger(-1);
        CoopService.setTimeListener(recu::set);

        String id = "3f6c2a9e-8b41-4d7a-9c5e-1a2b3c4d5e6f";
        // JSON illisible
        CoopService.onMessageArrived("umddcmid3b/time", "pas du json");
        // enveloppe invalide (v manquant)
        CoopService.onMessageArrived("umddcmid3b/time",
                "{ \"id\": \"" + id + "\", \"from\": \"SERV-time\", \"to\": \"*\","
                        + " \"ts\": \"2026-11-09T09:56:09Z\", \"type\": \"time\", \"payload\": { \"timestamp\": 1 } }");
        // payload time invalide (timestamp string)
        CoopService.onMessageArrived("umddcmid3b/time", enveloppeTime(
                gsonObjet("{ \"timestamp\": \"1\" }")));
        // enveloppe v1 : jamais signee, refusee
        CoopService.onMessageArrived("umddcmid3b/time",
                "{ \"v\": 1, \"id\": \"" + id + "\", \"from\": \"SERV-time\", \"to\": \"*\","
                        + " \"ts\": \"2026-11-09T09:56:09Z\", \"type\": \"time\", \"payload\": { \"timestamp\": 1 } }");
        // signature absente sur une v2
        CoopService.onMessageArrived("umddcmid3b/time",
                "{ \"v\": 2, \"id\": \"" + id + "\", \"from\": \"SERV-time\", \"to\": \"*\","
                        + " \"ts\": \"2026-11-09T09:56:09Z\", \"type\": \"time\", \"payload\": { \"timestamp\": 1 } }");
        // reponse coop sans ref connu
        CoopService.onMessageArrived("umddcmid3b/coop", enveloppeCommande("SERV-coop", "COM-1522",
                "{ \"command\": \"registerReply\", \"status\": \"ok\","
                        + " \"ref\": \"00000000-0000-4000-8000-000000000000\" }"));

        assertEquals(-1, recu.get(), "aucun message non conforme ne doit etre traite");
    }

    @Test
    void reponseCoopValideAvecRefConnuEstTraitee() throws Exception {
        donnees();
        AtomicInteger recu = new AtomicInteger(-1);
        CoopService.setTimeListener(recu::set);

        JsonObject args = new JsonObject();
        args.addProperty("status", "open");
        String requete = CoopService.construireCommande("setStatus", args);
        String ref = JsonParser.parseString(requete).getAsJsonObject().get("id").getAsString();

        String reponse = enveloppeCommande("SERV-coop", "COM-1522",
                "{ \"command\": \"setStatusReply\", \"status\": \"ok\", \"ref\": \"" + ref + "\","
                        + " \"args\": { \"id\": \"COM-1522\", \"status\": \"open\" } }");
        // ne doit rien lancer (client null) ni planter
        CoopService.onMessageArrived("umddcmid3b/coop", reponse);

        // une reponse adressee a une autre BP est ignoree meme avec un ref connu
        String autre = enveloppeCommande("SERV-coop", "COM-0001",
                "{ \"command\": \"setStatusReply\", \"status\": \"ok\", \"ref\": \"" + ref + "\" }");
        CoopService.onMessageArrived("umddcmid3b/coop", autre);
    }

    private static String enveloppeCommande(String from, String to, String payloadJson) throws Exception {
        JsonObject env = new JsonObject();
        env.addProperty("v", 2);
        env.addProperty("id", UUID.randomUUID().toString());
        env.addProperty("from", from);
        env.addProperty("to", to);
        env.addProperty("ts", "2026-12-01T10:00:00Z");
        env.addProperty("type", "command");
        env.add("payload", gsonObjet(payloadJson));
        env.addProperty("sig", TestKeys.signer(JsonCanonicalizer.canonicaliser(env)));
        return env.toString();
    }

    private static JsonObject gsonObjet(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }
}
