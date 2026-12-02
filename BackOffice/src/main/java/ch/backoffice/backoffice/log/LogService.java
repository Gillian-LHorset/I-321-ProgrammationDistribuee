package ch.backoffice.backoffice.log;

import ch.backoffice.backoffice.mqtt.MqttService;
import ch.backoffice.backoffice.serialisation.LogJsonSerializer;

/**
 * Envoie les logs du back-office sur umddcmid3b/log.
 * S'appuie sur LogJsonSerializer (enveloppe type "log", to "*") et sur le
 * client MQTT existant. Si MQTT n'est pas connecte, le log est simplement
 * perdu (trace sur stderr), sans faire planter l'appelant.
 */
public final class LogService {

    private static String emetteur = "COM-1522";

    private LogService() {
    }

    public static void definirEmetteur(String from) {
        emetteur = from;
    }

    public static void info(String text) {
        publier("info", text);
    }

    public static void warn(String text) {
        publier("warn", text);
    }

    public static void error(String text) {
        publier("error", text);
    }

    private static void publier(String level, String text) {
        try {
            MqttService.publish(MqttService.TOPIC_LOG,
                    LogJsonSerializer.serialize(emetteur, level, text));
        } catch (RuntimeException e) {
            System.err.println("Log MQTT non publie : " + e.getMessage());
        }
    }
}
