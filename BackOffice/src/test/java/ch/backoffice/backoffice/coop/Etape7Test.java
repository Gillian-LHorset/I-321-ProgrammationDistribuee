package ch.backoffice.backoffice.coop;

import ch.backoffice.backoffice.security.JsonCanonicalizer;
import ch.backoffice.backoffice.security.TestKeys;
import ch.backoffice.backoffice.serialisation.EnvelopeValidator;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests hors-ligne de l'etape 7 : commande delivery (enveloppe v2 signee,
 * args specialty/quantity) et traitement de getBalanceReply de la banque
 * (solde remonte au listener, reponses invalides ignorees).
 */
class Etape7Test {

    @BeforeAll
    static void clesDeTest() {
        TestKeys.configurer();
    }

    @Test
    void commandeDeliveryValideEnveloppeEtArgs() {
        CoopService.initialiser("{ \"Id\": \"COM-1522\", \"Name\": \"Au MontSQL\","
                + " \"Logo\": \"data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==\","
                + " \"Special\": { \"Id\": \"PROD-1522\", \"Name\": \"Macaron ON Cascade\","
                + " \"Picture\": \"data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==\", \"Price\": 2550 } }");

        String json = CoopService.construireDelivery(5);
        JsonObject env = JsonParser.parseString(json).getAsJsonObject();

        assertEquals("delivery", env.getAsJsonObject("payload").get("command").getAsString());
        assertEquals("COM-1522", env.get("from").getAsString());
        assertEquals("SERV-coop", env.get("to").getAsString());
        JsonObject args = env.getAsJsonObject("payload").getAsJsonObject("args");
        assertEquals("PROD-1522", args.get("specialty").getAsString());
        assertEquals(5, args.get("quantity").getAsInt());
        // l'enveloppe signee passe la validation de reception
        assertTrue(EnvelopeValidator.valider(json) != null,
                "l'enveloppe delivery doit etre acceptee par EnvelopeValidator");
    }

    private static String getBalanceReply(String to, String ref, String status, String argsJson)
            throws Exception {
        JsonObject env = new JsonObject();
        env.addProperty("v", 2);
        env.addProperty("id", UUID.randomUUID().toString());
        env.addProperty("from", "SERV-bank");
        env.addProperty("to", to);
        env.addProperty("ts", "2026-12-14T10:00:00Z");
        env.addProperty("type", "command");
        JsonObject payload = new JsonObject();
        payload.addProperty("command", "getBalanceReply");
        payload.addProperty("status", status);
        if (ref != null) {
            payload.addProperty("ref", ref);
        }
        if (argsJson != null) {
            payload.add("args", JsonParser.parseString(argsJson).getAsJsonObject());
        }
        env.add("payload", payload);
        env.addProperty("sig", TestKeys.signer(JsonCanonicalizer.canonicaliser(env)));
        return env.toString();
    }

    @Test
    void soldeRecuEstRemonteAuListener() throws Exception {
        CoopService.initialiser("{ \"Id\": \"COM-1522\", \"Name\": \"Au MontSQL\","
                + " \"Logo\": \"data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==\","
                + " \"Special\": { \"Id\": \"PROD-1522\", \"Name\": \"M\","
                + " \"Picture\": \"data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==\" } }");
        // un getBalance envoye : son id devient un ref attendu
        String requete = CoopService.construireCommande("getBalance", new JsonObject(), BankService.TOPIC_BANK);
        String ref = JsonParser.parseString(requete).getAsJsonObject().get("id").getAsString();

        AtomicInteger solde = new AtomicInteger(-1);
        BankService.setBalanceListener(solde::set);

        BankService.onMessageArrived(BankService.TOPIC_BANK,
                getBalanceReply("COM-1522", ref, "ok", "{ \"id\": \"COM-1522\", \"balance\": 10000 }"));
        assertEquals(10000, solde.get(), "le solde doit etre remonte au listener");

        // le ref est consomme : une reponse rejouee n'est plus traitee
        BankService.onMessageArrived(BankService.TOPIC_BANK,
                getBalanceReply("COM-1522", ref, "ok", "{ \"id\": \"COM-1522\", \"balance\": 999999 }"));
        assertEquals(10000, solde.get(), "une reponse rejouee ne doit pas etre traitee");
    }

    @Test
    void reponsesBanqueInvalidesSontIgnorees() throws Exception {
        CoopService.initialiser("{ \"Id\": \"COM-1522\", \"Name\": \"Au MontSQL\","
                + " \"Logo\": \"data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==\","
                + " \"Special\": { \"Id\": \"PROD-1522\", \"Name\": \"M\","
                + " \"Picture\": \"data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==\" } }");
        String requete = CoopService.construireCommande("getBalance", new JsonObject(), BankService.TOPIC_BANK);
        String ref = JsonParser.parseString(requete).getAsJsonObject().get("id").getAsString();

        AtomicInteger solde = new AtomicInteger(-1);
        BankService.setBalanceListener(solde::set);

        // adressee a une autre BP
        BankService.onMessageArrived(BankService.TOPIC_BANK,
                getBalanceReply("COM-0001", ref, "ok", "{ \"balance\": 1 }"));
        // status error
        BankService.onMessageArrived(BankService.TOPIC_BANK,
                getBalanceReply("COM-1522", ref, "error", null));
        // ref inconnu
        BankService.onMessageArrived(BankService.TOPIC_BANK,
                getBalanceReply("COM-1522", UUID.randomUUID().toString(), "ok", "{ \"balance\": 2 }"));
        // args sans balance
        BankService.onMessageArrived(BankService.TOPIC_BANK,
                getBalanceReply("COM-1522", ref, "ok", "{ \"id\": \"COM-1522\" }"));

        assertEquals(-1, solde.get(), "aucune reponse invalide ne doit etre traitee");

        // enveloppe v1 (non signee) : refusee par EnvelopeValidator
        String v1 = getBalanceReply("COM-1522", ref, "ok", "{ \"balance\": 3 }")
                .replace("\"v\": 2", "\"v\": 1");
        BankService.onMessageArrived(BankService.TOPIC_BANK, v1);
        assertEquals(-1, solde.get());
    }
}
