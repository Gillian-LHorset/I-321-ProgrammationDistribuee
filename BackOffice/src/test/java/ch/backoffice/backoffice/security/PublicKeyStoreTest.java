package ch.backoffice.backoffice.security;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.security.PublicKey;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Annuaire pubkeys : chargement, insensibilite a la casse (le depot UMDD
 * nomme SERV-Time.pub.pem pour l'emetteur "SERV-time"), absence -> null.
 */
class PublicKeyStoreTest {

    @BeforeAll
    static void clesDeTest() {
        TestKeys.configurer();
    }

    @Test
    void cleChargeeSansTenirCompteDeLaCasse() {
        PublicKey exact = PublicKeyStore.cleDe("SERV-time");
        assertNotNull(exact, "SERV-time.pub.pem doit etre chargee");
        PublicKey autreCasse = PublicKeyStore.cleDe("SERV-Time");
        assertNotNull(autreCasse, "la recherche doit tolerer la casse du nom de fichier");
        assertEquals(exact, autreCasse);
    }

    @Test
    void emetteurInconnuRenvoieNull() {
        assertNull(PublicKeyStore.cleDe("INCONNU-9999"));
    }

    private static void assertEquals(Object attendu, Object obtenu) {
        org.junit.jupiter.api.Assertions.assertEquals(attendu, obtenu);
    }
}
