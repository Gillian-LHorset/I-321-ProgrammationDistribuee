package ch.backoffice.backoffice;

import ch.backoffice.backoffice.config.Horaires;
import ch.backoffice.backoffice.models.bpModel;
import ch.backoffice.backoffice.mqtt.MqttService;

import ch.backoffice.backoffice.coop.BankService;
import ch.backoffice.backoffice.coop.CoopService;
import ch.backoffice.backoffice.serialisation.BpJsonDeserializer;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;


public class OfficeApplication extends Application {
    @Override
    public void start(Stage stage) throws IOException {
        FXMLLoader fxmlLoader = new FXMLLoader(OfficeApplication.class.getResource("office-view.fxml"));

        bpModel myOffice;
        String jsonBrut;
        try {
            jsonBrut = Files.readString(Path.of("C:/Users/pq60soi/Desktop/I-321-ProgrammationDistribuee/JSON/default.json"));
            myOffice = BpJsonDeserializer.deserialize(jsonBrut);
        } catch (IOException e) {
            throw new UncheckedIOException("Fichier JSON illisible", e);
        }

        Horaires horaires;
        try {
            horaires = Horaires.charger(Path.of("config.yml"));
        } catch (IOException e) {
            throw new UncheckedIOException("config.yml illisible", e);
        }
        Scene scene = new Scene(fxmlLoader.load(), 1000, 600);

        OfficeController controller = fxmlLoader.getController();
        controller.setBackOfficeData(myOffice);
        controller.setHoraires(horaires);
        // MQTT doit tourner avant les services (Launcher le fait deja :
        // start() est idempotent, un second appel est sans effet)
        MqttService.start();
        MqttService.setTimeListener(ts ->
                Platform.runLater(() -> controller.setTime(ts)));

        CoopService.initialiser(jsonBrut);
        BankService.setBalanceListener(centimes ->
                Platform.runLater(() -> controller.setSolde(centimes)));
        CoopService.setDeliveryListener(retour ->
                Platform.runLater(() -> controller.setDeliveryFeedback(retour)));
        BankService.demarrer();
        CoopService.demarrer();


        stage.setTitle("Au MontSQL");
        stage.setScene(scene);
        stage.show();
    }
}
