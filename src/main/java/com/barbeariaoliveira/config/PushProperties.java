package com.barbeariaoliveira.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Notificações do site (Web Push) com chaves VAPID.
 * Gere o par de chaves uma vez: npx web-push generate-vapid-keys
 *
 * @param habilitado   liga/desliga (PUSH_HABILITADO)
 * @param chavePublica chave pública VAPID (PUSH_CHAVE_PUBLICA) — vai para o navegador
 * @param chavePrivada chave privada VAPID (PUSH_CHAVE_PRIVADA) — SEGREDO, só no servidor
 * @param assunto      contato do remetente, ex.: mailto:contato@barbearia.com (PUSH_ASSUNTO)
 */
@ConfigurationProperties(prefix = "push")
public record PushProperties(
        boolean habilitado,
        String chavePublica,
        String chavePrivada,
        String assunto) {

    public boolean ativo() {
        return habilitado
                && chavePublica != null && !chavePublica.isBlank()
                && chavePrivada != null && !chavePrivada.isBlank();
    }
}
