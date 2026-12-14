package ch.backoffice.backoffice;

import ch.backoffice.backoffice.config.Horaires;
import ch.backoffice.backoffice.coop.CoopService;
import ch.backoffice.backoffice.models.bpModel;
import ch.backoffice.backoffice.mqtt.MqttService;
import ch.backoffice.backoffice.serialisation.LogJsonSerializer;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.function.Consumer;

public class OfficeController {
    @FXML
    public Label Id;
    public Label Name;
    public ImageView  Logo;
    public Label ProductId;
    public Label ProductName;
    public ImageView  ProductImage;
    public Label Time;
    public Label Status;
    public Label Solde;

    /** Panneau livraison (colonne droite). */
    public Label DeliveryProduit;
    public Label DeliveryPrixActuel;
    public TextField PrixField;
    public TextField QuantiteField;
    public Label DeliveryFeedback;

    private Horaires horaires;

    /** Dernier etat connu (null tant qu'aucun horaire MQTT recu). */
    private Boolean dernierEtatOuvert = null;

    /** Publication des logs (MQTT par defaut, remplacable pour les tests). */
    private Consumer<String> logPublisher = json -> MqttService.publish(MqttService.TOPIC_LOG, json);

    public void setHoraires(Horaires horaires) {
        this.horaires = horaires;
    }

    public void setLogPublisher(Consumer<String> logPublisher) {
        this.logPublisher = logPublisher;
    }

    @FXML
    public void setBackOfficeData(bpModel bp) {
        Id.setText(bp.ID);
        Name.setText(bp.Name);
        Logo.setImage(bp.Logo);
        ProductId.setText(bp.Special.ID);
        ProductName.setText(bp.Special.Name);
        ProductImage.setImage(bp.Special.Picture);

        // panneau livraison : specialite livree + prix pre-rempli (centimes -> CHF)
        DeliveryProduit.setText(bp.Special.Name);
        if (bp.Special.Price != null) {
            PrixField.setText(String.format("%.2f", bp.Special.Price / 100.0));
            majPrixActuel(bp.Special.Price);
        }
    }

    @FXML
    public void initialize() {
        QuantiteField.setText(String.valueOf(QUANTITE_LIVRAISON));
    }

    /** Rafraichit l'affichage du prix courant de la specialite. */
    private void majPrixActuel(double centimes) {
        DeliveryPrixActuel.setText(String.format("Prix actuel : %.2f CHF", centimes / 100.0));
    }

    /**
     * Livraison : applique le prix saisi (CHF -> centimes), valide la quantite
     * puis envoie la commande delivery a la cooperative.
     */
    public void onDeliveryButtonClick(ActionEvent event) throws IOException {
        double prix;
        int quantite;
        try {
            prix = Double.parseDouble(PrixField.getText().trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            DeliveryFeedback.setText("Prix invalide");
            return;
        }
        try {
            quantite = Integer.parseInt(QuantiteField.getText().trim());
        } catch (NumberFormatException e) {
            DeliveryFeedback.setText("Quantité invalide");
            return;
        }
        if (prix < 0) {
            DeliveryFeedback.setText("Le prix doit être positif");
            return;
        }
        if (quantite <= 0) {
            DeliveryFeedback.setText("La quantité doit être supérieure à 0");
            return;
        }
        long centimes = Math.round(prix * 100);
        CoopService.definirPrix(centimes);
        majPrixActuel(centimes);
        DeliveryFeedback.setText("Livraison en cours (" + quantite + " × " + ProductName.getText() + ")…");
        CoopService.envoyerDelivery(quantite);
    }

    /** Quantite de specialites fabriquees et livrees par clic. */
    private static final int QUANTITE_LIVRAISON = 5;

    /** Affiche le solde recupere via getBalance (centimes -> CHF). */
    public void setSolde(int centimes) {
        Solde.setText(String.format("Solde : %.2f CHF", centimes / 100.0));
    }

    /** Affiche le retour de la cooperative sur la livraison (confirmation/refus). */
    public void setDeliveryFeedback(String message) {
        DeliveryFeedback.setText(message);
    }

    public void setTime(Integer ts) {
        ZonedDateTime maintenant = Instant.ofEpochSecond(ts)
                .atZone(ZoneId.of("Europe/Zurich"));
        Time.setText(maintenant.format(DateTimeFormatter.ofPattern("HH:mm:ss")));

        boolean ouvert = horaires != null && horaires.estOuvert(maintenant.toLocalDateTime());
        Status.setText(ouvert ? "Ouvert" : "Fermé");
        Status.getStyleClass().setAll("status", ouvert ? "status-ouvert" : "status-ferme");
        publierTransition(ouvert);
    }

    /**
     * Publie un log MQTT uniquement lorsqu'on detecte une transition
     * (ouverture ou fermeture). Le premier etat recu sert de reference
     * et ne declenche pas de publication.
     */
    private void publierTransition(boolean ouvert) {
        if (dernierEtatOuvert != null) {
            if (dernierEtatOuvert == ouvert) {
                return;
            }
            String text = "La bp " + Name.getText() + " est " + (ouvert ? "ouvert" : "fermé");
            String json = LogJsonSerializer.serialize(Id.getText(), "info", text);
            try {
                logPublisher.accept(json);
            } catch (RuntimeException e) {
                System.err.println("Publication du log MQTT impossible : " + e.getMessage());
            }
        }
        dernierEtatOuvert = ouvert;
    }
}
