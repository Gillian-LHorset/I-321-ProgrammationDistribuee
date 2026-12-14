package ch.backoffice.backoffice.coop;

import ch.backoffice.backoffice.log.LogService;
import ch.backoffice.backoffice.mqtt.MqttService;
import ch.backoffice.backoffice.serialisation.EnvelopeValidator;
import com.google.gson.JsonObject;

import java.util.function.Consumer;

/**
 * Echange avec SERV-bank sur umddcmid3b/bank (voir Readme SERV-Bank du depot
 * UMDD) : getBalance (solde du compte de la bp, en centimes) et verification
 * du paiement apres une livraison.
 *
 * La banque ne traite que des requetes v2 signees avec la cle publiee dans
 * pubkeys/ ; ses reponses (getBalanceReply) sont verifiees par
 * EnvelopeValidator avec pubkeys/SERV-Bank.pub.pem.
 */
public class BankService {

    public static final String TOPIC_BANK = "umddcmid3b/bank";
    private static final String TO_BANK = "SERV-bank";

    /** Recoit le solde en centimes a chaque getBalanceReply valide. */
    private static Consumer<Integer> balanceListener;

    private BankService() {
    }

    public static void setBalanceListener(Consumer<Integer> listener) {
        balanceListener = listener;
    }

    /** Abonne le topic bank, sur le client MQTT existant. */
    public static void demarrer() {
        MqttService.subscribe(TOPIC_BANK, msg -> onMessageArrived(TOPIC_BANK, msg));
    }

    /** Envoie getBalance (avec retries) pour rafraichir le solde affiche. */
    public static void envoyerGetBalance() {
        String json = CoopService.construireCommande("getBalance", new JsonObject(), TO_BANK);
        CoopService.envoyerAvecRetry(TOPIC_BANK, json, "getBalance");
    }

    /**
     * Traite une reponse de la banque : enveloppe validee (signature), to ==
     * COM-1522, ref d'un getBalance envoye, status ok. Le solde (centimes) est
     * remonte au listener (interface).
     */
    public static void onMessageArrived(String topic, String json) {
        JsonObject env = EnvelopeValidator.valider(json);
        if (env == null) {
            return;
        }
        if (!CoopService.BP_ID.equals(env.get("to").getAsString())) {
            return;
        }
        JsonObject payload = env.getAsJsonObject("payload");
        String commande = payload.has("command") && payload.get("command").isJsonPrimitive()
                ? payload.get("command").getAsString() : "?";
        if (!"getBalanceReply".equals(commande)) {
            return;
        }
        String ref = payload.has("ref") && payload.get("ref").isJsonPrimitive()
                ? payload.get("ref").getAsString() : null;
        if (!CoopService.estRefEnAttente(ref)) {
            return;
        }
        CoopService.retirerRef(ref);

        if (!payload.has("status") || !"ok".equals(payload.get("status").getAsString())) {
            String message = payload.has("message") && payload.get("message").isJsonPrimitive()
                    ? payload.get("message").getAsString() : "";
            LogService.warn("getBalance refuse par la banque"
                    + (message.isEmpty() ? "" : " : " + message));
            return;
        }
        JsonObject args = payload.has("args") && payload.get("args").isJsonObject()
                ? payload.getAsJsonObject("args") : null;
        if (args == null || !args.has("balance") || !args.get("balance").isJsonPrimitive()
                || !args.get("balance").getAsJsonPrimitive().isNumber()) {
            LogService.warn("getBalanceReply sans solde exploitable");
            return;
        }
        int solde = args.get("balance").getAsInt();
        LogService.info("solde recupere : " + solde + " centimes");
        if (balanceListener != null) {
            balanceListener.accept(solde);
        }
    }
}
