package ch.backoffice.backoffice.security;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Interoperabilite avec le depot UMDD : la signature de l'exemple officiel
 * (doc/contracts/samples/time-v2.json, signee par la cle samples/sample-public.pem)
 * doit etre validee par notre canonicalisation (RFC 8785) et notre RSA
 * SHA-256 PKCS#1 v1.5. Preuve que nos enveloppes v2 seront acceptees par
 * les services UMDD.
 */
class SignatureInteropTest {

    @Test
    void laSignatureOfficielleUmddEstValidee() throws Exception {
        String json = new String(SignatureInteropTest.class.getResourceAsStream(
                "/samples/time-v2.json").readAllBytes(), StandardCharsets.UTF_8);
        JsonObject env = JsonParser.parseString(json).getAsJsonObject();

        JsonObject sansSig = env.deepCopy();
        String sig = sansSig.get("sig").getAsString();
        sansSig.remove("sig");

        String pem = new String(SignatureInteropTest.class.getResourceAsStream(
                "/samples/sample-public.pem").readAllBytes(), StandardCharsets.UTF_8)
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        var cle = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));

        Signature verif = Signature.getInstance("SHA256withRSA");
        verif.initVerify(cle);
        verif.update(JsonCanonicalizer.canonicaliser(sansSig));
        assertTrue(verif.verify(Base64.getDecoder().decode(sig)),
                "la signature de l'exemple UMDD doit etre validee par notre canonicalisation");
    }
}
