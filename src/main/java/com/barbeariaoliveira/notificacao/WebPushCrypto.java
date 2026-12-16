package com.barbeariaoliveira.notificacao;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Criptografia do Web Push usando só o Java (sem bibliotecas externas):
 * - RFC 8291 + RFC 8188 (aes128gcm): cifra a mensagem para o navegador do cliente.
 * - RFC 8292 (VAPID): assina um JWT ES256 que prova que a mensagem vem deste servidor.
 */
public final class WebPushCrypto {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TAMANHO_REGISTRO = 4096;
    private static final ECParameterSpec P256 = parametrosP256();

    private WebPushCrypto() {
    }

    /**
     * Cifra o conteúdo para uma inscrição do navegador.
     *
     * @param conteudo  texto da notificação (JSON)
     * @param p256dhB64 chave pública do navegador (base64url, 65 bytes)
     * @param authB64   segredo de autenticação do navegador (base64url, 16 bytes)
     * @return corpo da requisição já no formato aes128gcm
     */
    public static byte[] cifrar(byte[] conteudo, String p256dhB64, String authB64) throws GeneralSecurityException {
        byte[] uaPublica = b64(p256dhB64);
        byte[] auth = b64(authB64);
        if (uaPublica.length != 65 || uaPublica[0] != 0x04 || auth.length < 16) {
            throw new GeneralSecurityException("Chaves da inscrição inválidas");
        }

        // Par de chaves temporário deste envio
        KeyPairGenerator gerador = KeyPairGenerator.getInstance("EC");
        gerador.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
        KeyPair temporario = gerador.generateKeyPair();
        byte[] asPublica = pontoNaoComprimido((ECPublicKey) temporario.getPublic());

        // Segredo compartilhado (ECDH)
        KeyAgreement acordo = KeyAgreement.getInstance("ECDH");
        acordo.init(temporario.getPrivate());
        acordo.doPhase(chavePublica(uaPublica), true);
        byte[] segredoEcdh = acordo.generateSecret();

        // RFC 8291: IKM = HKDF(auth, ecdh, "WebPush: info" || 0 || ua_public || as_public, 32)
        byte[] prkChave = hmac(auth, segredoEcdh);
        byte[] infoChave = concat("WebPush: info".getBytes(StandardCharsets.US_ASCII), new byte[] {0},
                uaPublica, asPublica, new byte[] {1});
        byte[] ikm = Arrays.copyOf(hmac(prkChave, infoChave), 32);

        // RFC 8188: CEK e NONCE derivados com um salt aleatório
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] prk = hmac(salt, ikm);
        byte[] cek = Arrays.copyOf(hmac(prk, concat("Content-Encoding: aes128gcm".getBytes(StandardCharsets.US_ASCII),
                new byte[] {0, 1})), 16);
        byte[] nonce = Arrays.copyOf(hmac(prk, concat("Content-Encoding: nonce".getBytes(StandardCharsets.US_ASCII),
                new byte[] {0, 1})), 12);

        // Um registro só: conteúdo + delimitador 0x02 (último registro, sem enchimento)
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
        byte[] cifrado = aes.doFinal(concat(conteudo, new byte[] {2}));

        // Cabeçalho: salt(16) | rs(4) | idlen(1) | keyid(chave pública temporária)
        ByteBuffer cabecalho = ByteBuffer.allocate(16 + 4 + 1 + asPublica.length);
        cabecalho.put(salt).putInt(TAMANHO_REGISTRO).put((byte) asPublica.length).put(asPublica);
        return concat(cabecalho.array(), cifrado);
    }

    /**
     * JWT do VAPID (ES256) para o cabeçalho Authorization.
     *
     * @param audiencia      origem do serviço de push, ex.: https://fcm.googleapis.com
     * @param assunto        contato do remetente, ex.: mailto:contato@barbearia.com
     * @param chavePrivadaB64 chave privada VAPID (base64url, 32 bytes)
     * @param expiraEmSegundos instante de expiração (epoch, no máximo 24h à frente)
     */
    public static String jwtVapid(String audiencia, String assunto, String chavePrivadaB64, long expiraEmSegundos)
            throws GeneralSecurityException {
        String cabecalho = b64url("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
        String corpo = b64url(("{\"aud\":\"" + audiencia + "\",\"exp\":" + expiraEmSegundos
                + ",\"sub\":\"" + assunto + "\"}").getBytes(StandardCharsets.UTF_8));
        String assinado = cabecalho + "." + corpo;

        ECPrivateKey chave = (ECPrivateKey) KeyFactory.getInstance("EC")
                .generatePrivate(new ECPrivateKeySpec(new BigInteger(1, b64(chavePrivadaB64)), P256));
        Signature ecdsa = Signature.getInstance("SHA256withECDSA");
        ecdsa.initSign(chave);
        ecdsa.update(assinado.getBytes(StandardCharsets.US_ASCII));
        byte[] der = ecdsa.sign();
        return assinado + "." + b64url(derParaRS(der));
    }

    // ---------------- auxiliares ----------------

    private static ECParameterSpec parametrosP256() {
        try {
            KeyPairGenerator gerador = KeyPairGenerator.getInstance("EC");
            gerador.initialize(new ECGenParameterSpec("secp256r1"));
            return ((ECPublicKey) gerador.generateKeyPair().getPublic()).getParams();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Curva P-256 indisponível", e);
        }
    }

    private static ECPublicKey chavePublica(byte[] naoComprimido) throws GeneralSecurityException {
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(naoComprimido, 1, 33));
        BigInteger y = new BigInteger(1, Arrays.copyOfRange(naoComprimido, 33, 65));
        return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), P256));
    }

    private static byte[] pontoNaoComprimido(ECPublicKey chave) {
        return concat(new byte[] {4}, para32(chave.getW().getAffineX()), para32(chave.getW().getAffineY()));
    }

    /** Inteiro positivo em exatamente 32 bytes (big-endian). */
    private static byte[] para32(BigInteger valor) {
        byte[] bytes = valor.toByteArray();
        if (bytes.length == 32) {
            return bytes;
        }
        byte[] saida = new byte[32];
        int copiar = Math.min(bytes.length, 32);
        System.arraycopy(bytes, bytes.length - copiar, saida, 32 - copiar, copiar);
        return saida;
    }

    /** Assinatura ECDSA em DER → formato JWS (R||S, 64 bytes). */
    private static byte[] derParaRS(byte[] der) {
        int pos = 2;
        if ((der[1] & 0x80) != 0) {
            pos += der[1] & 0x7f;
        }
        int tamR = der[pos + 1];
        BigInteger r = new BigInteger(1, Arrays.copyOfRange(der, pos + 2, pos + 2 + tamR));
        pos += 2 + tamR;
        int tamS = der[pos + 1];
        BigInteger s = new BigInteger(1, Arrays.copyOfRange(der, pos + 2, pos + 2 + tamS));
        return concat(para32(r), para32(s));
    }

    private static byte[] hmac(byte[] chave, byte[] dados) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(chave, "HmacSHA256"));
        return mac.doFinal(dados);
    }

    private static byte[] concat(byte[]... partes) {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        for (byte[] parte : partes) {
            saida.writeBytes(parte);
        }
        return saida.toByteArray();
    }

    static byte[] b64(String valor) {
        return Base64.getUrlDecoder().decode(valor.trim().replace('+', '-').replace('/', '_').replace("=", ""));
    }

    static String b64url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
