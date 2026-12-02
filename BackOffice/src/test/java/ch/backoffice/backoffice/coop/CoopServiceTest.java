package ch.backoffice.backoffice.coop;

import ch.backoffice.backoffice.models.bpModel;
import ch.backoffice.backoffice.models.produit;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests hors-ligne de CoopService : construction de la bp / des commandes
 * (validation contre les schemas UMDD) et filtrage des messages recus.
 */
class CoopServiceTest {

    private static final String LOGO = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==";
    private static final String PICTURE = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==";
    private static final String PEM = "-----BEGIN PUBLIC KEY-----\n"
            + "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA7Q==\n"
            + "-----END PUBLIC KEY-----\n";

    private static bpModel bp() {
        return new bpModel("COM-1522", "Au MontSQL", null,
                new produit("PROD-1522", "Macaron ON Cascade", null, 2550.0));
    }

    private static void donnees() {
        CoopService.definirDonnees(bp(), LOGO, PICTURE, PEM);
    }

    @Test
    void bpConstruiteValideLeSchemaBp() {
        donnees();
        JsonObject bpJson = CoopService.construireBp();

        assertTrue(SchemaValidator.estValide("bp", bpJson),
                "la bp doit valider bp.schema.json : " + SchemaValidator.erreurs("bp", bpJson));
        assertEquals("COM-1522", bpJson.get("Id").getAsString());
        assertEquals("Au MontSQL", bpJson.get("Name").getAsString());
        assertEquals(LOGO, bpJson.get("Logo").getAsString());
        assertEquals(PEM, bpJson.get("PublicKey").getAsString());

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
    void prixNullEstOmis() {
        CoopService.definirDonnees(
                new bpModel("COM-1522", "Au MontSQL", null,
                        new produit("PROD-1522", "Macaron ON Cascade", null, null)),
                LOGO, PICTURE, PEM);
        JsonObject special = CoopService.construireBp().getAsJsonObject("Special");
        assertFalse(special.has("Price"));
        assertTrue(SchemaValidator.estValide("specialty", special));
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
        assertEquals(1, env.get("v").getAsInt());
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
    void base64NuEstReencodeEnDataUri() {
        assertEquals(LOGO, CoopService.enDataUri(LOGO));
        assertEquals(LOGO, CoopService.enDataUri("iVBORw0KGgoAAAANSUhEUg=="));
    }

    @Test
    void messageTimeValideEstRemonteAuListener() {
        AtomicInteger recu = new AtomicInteger(-1);
        CoopService.setTimeListener(recu::set);

        String json = "{ \"v\": 1, \"id\": \"3f6c2a9e-8b41-4d7a-9c5e-1a2b3c4d5e6f\","
                + " \"from\": \"SERV-time\", \"to\": \"*\", \"ts\": \"2026-11-09T09:56:09Z\","
                + " \"type\": \"time\", \"payload\": { \"timestamp\": 1794218169 } }";
        CoopService.onMessageArrived("umddcmid3b/time", json);
        assertEquals(1794218169, recu.get());
    }

    @Test
    void messagesNonConformesSontIgnoresSilencieusement() {
        AtomicInteger recu = new AtomicInteger(-1);
        CoopService.setTimeListener(recu::set);

        // JSON illisible
        CoopService.onMessageArrived("umddcmid3b/time", "pas du json");
        // enveloppe invalide (v manquant)
        CoopService.onMessageArrived("umddcmid3b/time",
                "{ \"id\": \"3f6c2a9e-8b41-4d7a-9c5e-1a2b3c4d5e6f\", \"from\": \"SERV-time\", \"to\": \"*\","
                        + " \"ts\": \"2026-11-09T09:56:09Z\", \"type\": \"time\", \"payload\": { \"timestamp\": 1 } }");
        // payload time invalide (timestamp string)
        CoopService.onMessageArrived("umddcmid3b/time",
                "{ \"v\": 1, \"id\": \"3f6c2a9e-8b41-4d7a-9c5e-1a2b3c4d5e6f\", \"from\": \"SERV-time\", \"to\": \"*\","
                        + " \"ts\": \"2026-11-09T09:56:09Z\", \"type\": \"time\", \"payload\": { \"timestamp\": \"1\" } }");
        // reponse coop sans ref connu
        CoopService.onMessageArrived("umddcmid3b/coop",
                "{ \"v\": 1, \"id\": \"3f6c2a9e-8b41-4d7a-9c5e-1a2b3c4d5e6f\", \"from\": \"SERV-coop\", \"to\": \"COM-1522\","
                        + " \"ts\": \"2026-11-09T09:56:09Z\", \"type\": \"command\","
                        + " \"payload\": { \"command\": \"registerReply\", \"status\": \"ok\","
                        + " \"ref\": \"00000000-0000-4000-8000-000000000000\" } }");

        assertEquals(-1, recu.get(), "aucun message non conforme ne doit etre traite");
    }

    @Test
    void reponseCoopValideAvecRefConnuEstTraitee(@TempDir Path temp) {
        donnees();
        JsonObject args = new JsonObject();
        args.addProperty("status", "open");
        String requete = CoopService.construireCommande("setStatus", args);
        String ref = JsonParser.parseString(requete).getAsJsonObject().get("id").getAsString();

        String reponse = "{ \"v\": 1, \"id\": \"" + UUID.randomUUID() + "\", \"from\": \"SERV-coop\","
                + " \"to\": \"COM-1522\", \"ts\": \"2026-12-01T10:00:00Z\", \"type\": \"command\","
                + " \"payload\": { \"command\": \"setStatusReply\", \"status\": \"ok\", \"ref\": \"" + ref + "\","
                + " \"args\": { \"id\": \"COM-1522\", \"status\": \"open\" } } }";
        // ne doit rien lancer (client null) ni planter
        CoopService.onMessageArrived("umddcmid3b/coop", reponse);

        // une reponse adresee a une autre BP est ignoree meme avec un ref connu
        String autre = reponse.replace("\"to\": \"COM-1522\"", "\"to\": \"COM-0001\"");
        CoopService.onMessageArrived("umddcmid3b/coop", autre);
    }

    @Test
    void rsaKeyStoreGenereEtReutiliseUnePaire(@TempDir Path temp) throws Exception {
        String pem1 = RsaKeyStore.clePubliquePem(temp);
        assertTrue(pem1.startsWith("-----BEGIN PUBLIC KEY-----\n"));
        assertTrue(pem1.endsWith("-----END PUBLIC KEY-----\n"));
        assertTrue(Files.exists(temp.resolve("private-key.pem")));

        // la paire est stable : deux appels returned la meme cle publique
        String pem2 = RsaKeyStore.clePubliquePem(temp);
        assertEquals(pem1, pem2);

        // la cle publique valide le champ PublicKey du schema bp
        donnees();
        CoopService.definirDonnees(bp(), LOGO, PICTURE, pem1);
        assertTrue(SchemaValidator.estValide("bp", CoopService.construireBp()));
    }

    @Test
    void rsaKeyStoreCleDifferenteSiDossierDifferent(@TempDir Path temp) throws Exception {
        String pem1 = RsaKeyStore.clePubliquePem(temp.resolve("a"));
        String pem2 = RsaKeyStore.clePubliquePem(temp.resolve("b"));
        assertNotEquals(pem1, pem2);
    }

    @Test
    void envSeParseCorrectement(@TempDir Path temp) throws Exception {
        Path f = temp.resolve(".env");
        Files.writeString(f, "# commentaire\nMQTT_USER=ict\nMQTT_PASSWORD=\"321\"\nLIGNE_SANS_EGAL\n\nMQTT_HOST=exemple\n");
        Map<String, String> vars = Env.charger(f);
        assertEquals("ict", vars.get("MQTT_USER"));
        assertEquals("321", vars.get("MQTT_PASSWORD"));
        assertEquals("exemple", vars.get("MQTT_HOST"));
        assertTrue(Env.charger(temp.resolve("inexistant.env")).isEmpty());
    }
}
