package com.barbeariaoliveira.notificacao;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import com.barbeariaoliveira.config.BarbeariaProperties;
import com.barbeariaoliveira.config.JwtProperties;
import com.barbeariaoliveira.entity.Agendamento;

/**
 * Arquivo de calendário (.ics) de um agendamento, com alertas 2 horas e 30 minutos antes.
 *
 * O link leva um código (HMAC do ID) para ninguém conseguir baixar o .ics de outros
 * agendamentos só trocando o número na URL.
 */
@Component
public class CalendarioIcs {

    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC);

    private final BarbeariaProperties barbeariaProperties;
    private final byte[] chave;

    public CalendarioIcs(BarbeariaProperties barbeariaProperties, JwtProperties jwtProperties) {
        this.barbeariaProperties = barbeariaProperties;
        this.chave = ("calendario:" + jwtProperties.segredo()).getBytes(StandardCharsets.UTF_8);
    }

    /** Caminho público do .ics (o front acrescenta o endereço da API na frente). */
    public String caminho(Agendamento agendamento) {
        return "/api/public/agendamentos/" + agendamento.getId() + "/calendario.ics?codigo=" + codigo(agendamento.getId());
    }

    /** Caminho para inscrever o navegador nos lembretes (mesmo código do .ics). */
    public String caminhoLembrete(Agendamento agendamento) {
        return "/api/public/agendamentos/" + agendamento.getId() + "/lembretes?codigo=" + codigo(agendamento.getId());
    }

    public boolean codigoValido(Long id, String codigo) {
        if (codigo == null) {
            return false;
        }
        return MessageDigest.isEqual(
                codigo(id).getBytes(StandardCharsets.UTF_8),
                codigo.getBytes(StandardCharsets.UTF_8));
    }

    public String gerar(Agendamento a) {
        String titulo = a.getServico().getNome() + " · " + barbeariaProperties.nome();
        String descricao = a.getServico().getNome() + " com " + a.getBarbeiro().getNome() + ".\n"
                + "Para remarcar ou cancelar, fale com a barbearia.";
        String endereco = barbeariaProperties.endereco() == null ? "" : barbeariaProperties.endereco();

        return String.join("\r\n",
                "BEGIN:VCALENDAR",
                "VERSION:2.0",
                "PRODID:-//" + texto(barbeariaProperties.nome()) + "//Agendamento//PT-BR",
                "CALSCALE:GREGORIAN",
                "METHOD:PUBLISH",
                "BEGIN:VEVENT",
                "UID:agendamento-" + a.getId() + "@barbearia",
                "DTSTAMP:" + UTC.format(Instant.now()),
                "DTSTART:" + UTC.format(a.getDataHoraInicio()),
                "DTEND:" + UTC.format(a.getDataHoraFim()),
                "SUMMARY:" + texto(titulo),
                "DESCRIPTION:" + texto(descricao),
                "LOCATION:" + texto(endereco),
                "BEGIN:VALARM",
                "ACTION:DISPLAY",
                "DESCRIPTION:" + texto("O seu " + a.getServico().getNome() + " é daqui a 2 horas"),
                "TRIGGER:-PT2H",
                "END:VALARM",
                "BEGIN:VALARM",
                "ACTION:DISPLAY",
                "DESCRIPTION:" + texto("O seu " + a.getServico().getNome() + " é daqui a 30 minutos"),
                "TRIGGER:-PT30M",
                "END:VALARM",
                "END:VEVENT",
                "END:VCALENDAR",
                "");
    }

    private String codigo(Long id) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(chave, "HmacSHA256"));
            byte[] assinatura = mac.doFinal(String.valueOf(id).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(assinatura).substring(0, 16);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("Falha ao gerar código do calendário", e);
        }
    }

    /** Escapa texto no formato iCalendar (RFC 5545). */
    private static String texto(String s) {
        return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\n", "\\n");
    }
}
