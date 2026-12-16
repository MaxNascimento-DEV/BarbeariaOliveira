package com.barbeariaoliveira.entity;

import java.time.Instant;

import org.hibernate.annotations.CreationTimestamp;

import jakarta.persistence.*;
import lombok.*;

/** Navegador de um cliente inscrito para receber notificações (lembretes) do site. */
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Entity
@Table(name = "push_inscricao")
public class PushInscricao {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Endereço do serviço de push do navegador (ex.: https://fcm.googleapis.com/...)
    @Column(nullable = false, length = 1000)
    private String endpoint;

    // Chaves do navegador para cifrar a mensagem
    @Column(nullable = false, length = 200)
    private String p256dh;

    @Column(nullable = false, length = 100)
    private String auth;

    // Os lembretes vão para todos os agendamentos deste telefone
    @Column(name = "telefone_cliente", nullable = false, length = 20)
    private String telefoneCliente;

    @CreationTimestamp
    @Column(name = "criado_em", nullable = false, updatable = false)
    private Instant criadoEm;
}
