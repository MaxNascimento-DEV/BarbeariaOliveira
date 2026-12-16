package com.barbeariaoliveira.notificacao;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.barbeariaoliveira.config.PushProperties;
import com.barbeariaoliveira.entity.PushInscricao;

/** Envia uma notificação Web Push para o navegador de um cliente. */
@Component
public class WebPushSender {

    private static final Logger log = LoggerFactory.getLogger(WebPushSender.class);

    public enum Resultado {
        ENVIADO,
        /** O navegador cancelou a inscrição (desinstalou, limpou dados...): apagar do banco */
        EXPIRADO,
        FALHOU
    }

    private final PushProperties properties;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public WebPushSender(PushProperties properties) {
        this.properties = properties;
    }

    /**
     * @param titulo título da notificação
     * @param texto  texto da notificação
     * @param url    página aberta ao tocar (caminho do site, ex.: "/")
     */
    public Resultado enviar(PushInscricao inscricao, String titulo, String texto, String url) {
        if (!properties.ativo()) {
            return Resultado.FALHOU;
        }
        try {
            String json = "{\"title\":" + json(titulo) + ",\"body\":" + json(texto) + ",\"url\":" + json(url) + "}";
            byte[] corpo = WebPushCrypto.cifrar(json.getBytes(StandardCharsets.UTF_8),
                    inscricao.getP256dh(), inscricao.getAuth());

            URI destino = URI.create(inscricao.getEndpoint());
            String audiencia = destino.getScheme() + "://" + destino.getHost();
            long expira = Instant.now().plus(Duration.ofHours(12)).getEpochSecond();
            String jwt = WebPushCrypto.jwtVapid(audiencia, assunto(), properties.chavePrivada(), expira);

            HttpRequest requisicao = HttpRequest.newBuilder(destino)
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "vapid t=" + jwt + ", k=" + properties.chavePublica().trim())
                    .header("Content-Encoding", "aes128gcm")
                    .header("Content-Type", "application/octet-stream")
                    .header("TTL", "86400")
                    .header("Urgency", "high")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(corpo))
                    .build();

            int status = http.send(requisicao, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 404 || status == 410) {
                return Resultado.EXPIRADO;
            }
            if (status >= 200 && status < 300) {
                return Resultado.ENVIADO;
            }
            log.warn("Web Push: serviço respondeu HTTP {} para {}", status, destino.getHost());
            return Resultado.FALHOU;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            log.warn("Web Push: inscrição inválida ({})", e.getMessage());
            return Resultado.EXPIRADO;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Resultado.FALHOU;
        } catch (Exception e) {
            log.warn("Web Push: falha no envio ({})", e.getClass().getSimpleName());
            return Resultado.FALHOU;
        }
    }

    private String assunto() {
        String assunto = properties.assunto();
        return assunto == null || assunto.isBlank() ? "mailto:contato@barbearia.local" : assunto.trim();
    }

    private static String json(String texto) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : texto.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
