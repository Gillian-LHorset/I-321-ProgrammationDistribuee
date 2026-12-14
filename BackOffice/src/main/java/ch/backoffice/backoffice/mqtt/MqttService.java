package ch.backoffice.backoffice.mqtt;

import ch.backoffice.backoffice.serialisation.EnvelopeValidator;
import ch.backoffice.backoffice.serialisation.TimeJsonDeserializer;

import org.eclipse.paho.client.mqttv3.*;

import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;


import java.nio.charset.StandardCharsets;

import java.util.Date;

import java.time.Instant;

import java.util.function.Consumer;


public class MqttService {


    private static MqttClient client;

    /** Topic sur lequel le back-office publie ses logs (ouvert/ferme). */
    public static final String TOPIC_LOG = "umddcmid3b/log";

    private static Consumer<Integer> timeListener;

    /** Handlers additionnels par topic (coop, time...). */
    private static final java.util.Map<String, Consumer<String>> handlers = new java.util.concurrent.ConcurrentHashMap<>();

    /** Dernier instant (ms) où une enveloppe SERV-Time a été reçue. */
    private static volatile long lastServTimeAt = 0L;

    /** Si aucune enveloppe SERV-Time depuis ce délai, on accepte le format plat. */
    private static final long SERV_TIME_TIMEOUT_MS = 5000L;

    public static void setTimeListener(Consumer<Integer> listener) {
        timeListener = listener;
    }

    /** Abonne un topic ; si le client n'est pas encore connecte, l'abonnement est applique apres le connect(). */
    public static void subscribe(String topic, Consumer<String> handler) {
        handlers.put(topic, handler);
        try {
            if (client != null && client.isConnected()) {
                client.subscribe(topic);
            }
        } catch (MqttException e) {
            throw new RuntimeException(e);
        }
    }

    public static boolean isConnected() {
        return client != null && client.isConnected();
    }

    /** Demarre le client MQTT (idempotent : un seul client, meme si appele deux fois). */
    public static synchronized void start() {
        if (client != null) {
            return;
        }
        try {
            client = new MqttClient("tcp://mqtt.blue.section-inf.ch:1883",
                    MqttClient.generateClientId(),
                    new MemoryPersistence());
            MqttConnectOptions options = new MqttConnectOptions();
            options.setUserName("ict");
            options.setPassword("321".toCharArray());
            client.setCallback(new MqttCallback() {
                @Override
                public void messageArrived(String topic, MqttMessage message) {
                    String payload = new String(message.getPayload(), StandardCharsets.UTF_8);

                    if (enveloppeNonValidee(payload)) {
                        // raison detaillee (v1, signature, emetteur inconnu) loguee
                        // par EnvelopeValidator ; contenu non traite
                        return;
                    }

                    Consumer<String> handler = handlers.get(topic);
                    if (handler != null) {
                        handler.accept(payload);
                    }

                    Integer timestamp = TimeJsonDeserializer.deserialize(payload);
                    if (timestamp == null) return;

                    long now = System.currentTimeMillis();
                    if (TimeJsonDeserializer.isServTimeEnvelope(payload)) {
                        // Enveloppe SERV-Time : source faisant autorité (l'offset y est déjà appliqué)
                        lastServTimeAt = now;
                        if (timeListener != null) {
                            timeListener.accept(timestamp);
                        }
                    } else if (now - lastServTimeAt > SERV_TIME_TIMEOUT_MS) {
                        // SERV-Time silencieux : on retombe sur le format plat (instance legacy)
                        if (timeListener != null) {
                            timeListener.accept(timestamp);
                        }
                    }
                    // Sinon : message plat d'une seconde instance publiée en parallèle
                    // sur le même topic -> ignoré (mais visible dans le log brut ci-dessus)
                }

                @Override
                public void connectionLost(Throwable cause) {
                    System.err.println("Connexion perdue : " + cause.getMessage());
                }

                @Override
                public void deliveryComplete(IMqttDeliveryToken token) {
                }
            });
            client.connect(options);
            client.subscribe("umddcmid3b/timebackup");
            for (String topic : handlers.keySet()) {
                client.subscribe(topic);
            }
        } catch (MqttException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * true si le message a la forme d'une enveloppe (v + type) mais n'a pas
     * pu etre valide (structure, signature ou emetteur inconnu) : son contenu
     * ne doit pas etre traite. Les messages hors enveloppe (ancien format plat
     * de l'instance time legacy) ne sont pas concernes.
     */
    private static boolean enveloppeNonValidee(String payload) {
        try {
            com.google.gson.JsonObject o = com.google.gson.JsonParser.parseString(payload).getAsJsonObject();
            return o.has("v") && o.has("type") && EnvelopeValidator.valider(payload) == null;
        } catch (Exception e) {
            return false;
        }
    }

    public static void publish(String topic, String payload) {
        try {
            MqttMessage msg = new MqttMessage(payload.getBytes());
            client.publish(topic, msg);
        } catch (MqttException e) {
            throw new RuntimeException(e);
        }
    }

    public static void stop() {
        try {
            if (client != null && client.isConnected()) {
                client.disconnect();
            }
        } catch (MqttException e) {
            throw new RuntimeException(e);
        }
    }
}
