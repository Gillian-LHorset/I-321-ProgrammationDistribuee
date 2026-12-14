package ch.backoffice.backoffice.coop;

import ch.backoffice.backoffice.log.LogService;
import ch.backoffice.backoffice.mqtt.MqttService;
import ch.backoffice.backoffice.security.JsonCanonicalizer;
import ch.backoffice.backoffice.security.MessageSigner;
import ch.backoffice.backoffice.serialisation.EnvelopeValidator;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Echange avec SERV-coop sur umddcmid3b/coop et abonnement a l'heure
 * officielle sur umddcmid3b/time, via le client MQTT existant (MqttService).
 *
 * Envelope : { v:2, id: UUID v4, from: "COM-1522", to, ts: UTC ISO 8601,
 *               type, payload, sig }. Seuls les messages recus dont
 *               to == "COM-1522", avec une signature validee et
 *               payload.ref == id d'une requete envoyee sont traites.
 */
public class CoopService {

    public static final String BP_ID = "COM-1522";
    public static final String TOPIC_COOP = "umddcmid3b/coop";
    public static final String TOPIC_TIME = "umddcmid3b/time";
    private static final String TO_SERVEUR = "SERV-coop";

    private static String name;
    private static String logo;
    private static String specialId;
    private static String specialName;
    private static String specialPicture;
    private static Long priceCentimes;

    /** Ids des requetes envoyees, en attente de reponse (payload.ref). */
    private static final Set<String> refsEnAttente = ConcurrentHashMap.newKeySet();

    private static Consumer<Integer> timeListener;

    /** Recoit le statut de chaque reponse a une livraison (interface). */
    private static Consumer<String> deliveryListener;

    private CoopService() {
    }

    /**
     * Renseigne les donnees de la bp a partir du JSON existant (default.json).
     * La cle publique n'y figure plus : elle vit dans pubkeys/ du depot UMDD.
     */
    public static void initialiser(String jsonBrut) {
        JsonObject root = JsonParser.parseString(jsonBrut).getAsJsonObject();
        JsonObject sp = root.getAsJsonObject("Special");
        name = root.get("Name").getAsString();
        logo = root.get("Logo").getAsString();
        specialId = sp.get("Id").getAsString();
        specialName = sp.get("Name").getAsString();
        specialPicture = sp.get("Picture").getAsString();
        priceCentimes = (sp.has("Price") && !sp.get("Price").isJsonNull())
                ? Math.round(sp.get("Price").getAsDouble()) : null;
        LogService.definirEmetteur(BP_ID);
    }

    public static void setTimeListener(Consumer<Integer> listener) {
        timeListener = listener;
    }

    public static void setDeliveryListener(Consumer<String> listener) {
        deliveryListener = listener;
    }

    /**
     * Abonne les topics coop/time puis, des que MQTT est connecte (attente en
     * exponential backoff), envoie register, setStatus "open" puis getBalance.
     */
    public static void demarrer() {
        MqttService.subscribe(TOPIC_COOP, msg -> onMessageArrived(TOPIC_COOP, msg));
        MqttService.subscribe(TOPIC_TIME, msg -> onMessageArrived(TOPIC_TIME, msg));
        Thread t = new Thread(() -> {
            try {
                attendreConnexion();
                LogService.info("demarrage du back-office " + BP_ID);
                envoyerRegister();
                envoyerSetStatus("open");
                BankService.envoyerGetBalance();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                LogService.error("erreur coop : " + e.getMessage());
                System.err.println("Erreur CoopService : " + e.getMessage());
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /**
     * Design for failure : au lieu d'un timeout fixe de 30 s, attente en
     * exponential backoff (500 ms, doublement jusqu'a 30 s) de la connexion
     * MQTT. Ne renonce jamais : les envois partiront des que possible.
     */
    private static void attendreConnexion() throws InterruptedException {
        long delai = 500;
        int tentative = 1;
        while (!MqttService.isConnected()) {
            LogService.warn("MQTT non connecte (attente " + tentative + ") ; nouvelle tentative dans " + delai + " ms");
            Thread.sleep(delai);
            delai = Math.min(delai * 2, 30000);
            tentative++;
        }
    }

    /**
     * Publie avec retries en exponential backoff (500 ms double jusqu'a 30 s,
     * sans limite) : si le broker ou la connexion est momentanement indisponible,
     * l'envoi finit par partir plutot que d'etre abandonne apres un timeout fixe.
     */
    public static void envoyerAvecRetry(String topic, String json, String nom) {
        long delai = 500;
        int tentative = 1;
        while (true) {
            try {
                MqttService.publish(topic, json);
                LogService.info(nom + " envoye (tentative " + tentative + ", id=" + idEnvoye(json) + ")");
                return;
            } catch (RuntimeException e) {
                LogService.warn(nom + " non envoye (tentative " + tentative + ") : " + e.getMessage()
                        + " ; nouvelle tentative dans " + delai + " ms");
                try {
                    Thread.sleep(delai);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
                delai = Math.min(delai * 2, 30000);
                tentative++;
            }
        }
    }

    /** Envoie la commande register avec la fiche bp complete. */
    public static void envoyerRegister() {
        JsonObject args = new JsonObject();
        args.add("bp", construireBp());
        String json = construireCommande("register", args);
        envoyerAvecRetry(TOPIC_COOP, json, "register");
    }

    /** Envoie la commande setStatus. */
    public static void envoyerSetStatus(String status) {
        JsonObject args = new JsonObject();
        args.addProperty("status", status);
        String json = construireCommande("setStatus", args);
        envoyerAvecRetry(TOPIC_COOP, json, "setStatus");
    }

    /**
     * Fabrique des specialites et envoie la commande delivery a la
     * cooperative (quantite > 0 de la specialite de la bp).
     */
    public static void envoyerDelivery(int quantite) {
        String json = construireDelivery(quantite);
        Thread t = new Thread(() -> envoyerAvecRetry(TOPIC_COOP, json, "delivery"));
        t.setDaemon(true);
        t.start();
    }

    /** Construit l'enveloppe delivery signee (args specialty/quantity). */
    public static String construireDelivery(int quantite) {
        JsonObject args = new JsonObject();
        args.addProperty("specialty", specialId);
        args.addProperty("quantity", quantite);
        return construireCommande("delivery", args);
    }

    /** Definit le prix de la specialite en centimes (gestion depuis l'interface). */
    public static void definirPrix(long centimes) {
        priceCentimes = centimes;
        LogService.info("prix de la specialite mis a jour : " + centimes + " centimes");
    }

    /** Construit la fiche bp (champs metier en PascalCase, prix en centimes). */
    public static JsonObject construireBp() {
        JsonObject bp = new JsonObject();
        bp.addProperty("Id", BP_ID);
        bp.addProperty("Name", name);
        bp.addProperty("Logo", enDataUri(logo));
        JsonObject sp = new JsonObject();
        sp.addProperty("Id", specialId);
        sp.addProperty("Name", specialName);
        sp.addProperty("Picture", enDataUri(specialPicture));
        if (priceCentimes != null) {
            sp.addProperty("Price", priceCentimes);
        }
        bp.add("Special", sp);
        return bp;
    }

    /**
     * Construit l'enveloppe de commande v2 signee (id UUID v4, from COM-1522,
     * to SERV-coop, ts UTC ISO 8601, type "command", status "pending", sig)
     * et memorise l'id de la requete pour filtrer les reponses.
     */
    public static String construireCommande(String commande, JsonObject args) {
        return construireCommande(commande, args, TO_SERVEUR);
    }

    /** Variante pour un autre destinataire (ex. SERV-bank). */
    public static String construireCommande(String commande, JsonObject args, String destinataire) {
        JsonObject payload = new JsonObject();
        payload.addProperty("command", commande);
        payload.addProperty("status", "pending");
        payload.add("args", args);

        JsonObject env = new JsonObject();
        env.addProperty("v", 2);
        env.addProperty("id", UUID.randomUUID().toString());
        env.addProperty("from", BP_ID);
        env.addProperty("to", destinataire);
        env.addProperty("ts", Instant.now().toString());
        env.addProperty("type", "command");
        env.add("payload", payload);
        env.addProperty("sig",
                MessageSigner.signer(JsonCanonicalizer.canonicaliser(env)));

        String json = env.toString();
        refsEnAttente.add(env.get("id").getAsString());
        return json;
    }

    /** @return true si une reponse portant ce ref est attendue. */
    public static boolean estRefEnAttente(String ref) {
        return ref != null && refsEnAttente.contains(ref);
    }

    /** Retire un ref de la liste des requetes en attente (reponse recue). */
    public static void retirerRef(String ref) {
        refsEnAttente.remove(ref);
    }

    /** Si la chaine n'est pas deja une data URI, l'enrobe en PNG base64. */
    public static String enDataUri(String s) {
        if (s != null && s.startsWith("data:")) {
            return s;
        }
        return "data:image/png;base64," + s;
    }

    /**
     * Traite un message recu : l'enveloppe est d'abord validee (champs
     * obligatoires), les messages non conformes sont ignores silencieusement.
     * Sur /coop : seules les reponses to == "COM-1522" avec un ref connu sont
     * traitees (affichage de payload.status et payload.message).
     * Sur /time : affichage console de payload.timestamp (Unix, secondes).
     */
    public static void onMessageArrived(String topic, String json) {
        JsonObject env = EnvelopeValidator.valider(json);
        if (env == null) {
            return;
        }
        if (TOPIC_COOP.equals(topic)) {
            if (!BP_ID.equals(env.get("to").getAsString())) {
                return;
            }
            JsonObject payload = env.getAsJsonObject("payload");
            if (!payload.has("ref") || !payload.get("ref").isJsonPrimitive()
                    || !refsEnAttente.contains(payload.get("ref").getAsString())) {
                return;
            }
            String commande = payload.has("command") && payload.get("command").isJsonPrimitive()
                    ? payload.get("command").getAsString() : "?";
            String status = payload.has("status") && payload.get("status").isJsonPrimitive()
                    ? payload.get("status").getAsString() : "?";
            String message = payload.has("message") && payload.get("message").isJsonPrimitive()
                    ? payload.get("message").getAsString() : "";
            System.out.println("[coop] " + commande + " status=" + status
                    + (message.isEmpty() ? "" : " message=" + message));
            LogService.info("reponse coop recue : " + commande + ", status=" + status
                    + (message.isEmpty() ? "" : ", message=" + message));
            // le ref est consomme : une reponse rejouee ne sera plus traitee
            refsEnAttente.remove(payload.get("ref").getAsString());
            if ("deliveryReply".equals(commande)) {
                informerDelivery(payload, status, message);
                if ("ok".equals(status)) {
                    // livraison confirmee : verification du paiement aupres de la banque
                    Thread t = new Thread(BankService::envoyerGetBalance);
                    t.setDaemon(true);
                    t.start();
                }
            }
        } else if (TOPIC_TIME.equals(topic)) {
            JsonObject payload = env.getAsJsonObject("payload");
            if (payload.has("timestamp") && payload.get("timestamp").isJsonPrimitive()
                    && payload.get("timestamp").getAsJsonPrimitive().isNumber()) {
                int ts = payload.get("timestamp").getAsInt();
                if (timeListener != null) {
                    timeListener.accept(ts);
                }
            }
        }
    }

    /** Construit le retour de livraison (interface) puis notifie le listener. */
    private static void informerDelivery(JsonObject payload, String status, String message) {
        String retour;
        if ("ok".equals(status) && payload.has("args") && payload.get("args").isJsonObject()) {
            JsonObject args = payload.getAsJsonObject("args");
            Integer stock = args.has("stock") && args.get("stock").isJsonPrimitive()
                    ? args.get("stock").getAsInt() : null;
            Integer amount = args.has("amount") && args.get("amount").isJsonPrimitive()
                    ? args.get("amount").getAsInt() : null;
            retour = "Livraison confirmée"
                    + (amount != null ? " : paiement de " + String.format("%.2f", amount / 100.0) + " CHF" : "")
                    + (stock != null ? " (stock coopérative : " + stock + ")" : "");
        } else {
            retour = "Livraison refusée" + (message.isEmpty() ? "" : " : " + message);
        }
        if (deliveryListener != null) {
            deliveryListener.accept(retour);
        }
    }

    private static String idEnvoye(String json) {
        return JsonParser.parseString(json).getAsJsonObject().get("id").getAsString();
    }
}
