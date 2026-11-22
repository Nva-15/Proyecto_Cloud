package com.proyecto.panaderialosandes.models;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

// Bandeja de salida de correos (patron Transactional Outbox): la fila se crea en la MISMA
// transaccion que la venta, y un trabajador en segundo plano la envia. Guarda toda la trazabilidad.
@Getter
@Setter
@Entity
@Table(name = "notificaciones", indexes = {
        @Index(name = "idx_notificacion_estado", columnList = "estado, proximo_intento"),
        @Index(name = "idx_notificacion_mensaje", columnList = "mensaje_id") })
public class Notificacion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // evita duplicados: una sola notificacion por venta y tipo (p. ej. "comprobante-venta-15")
    @Column(name = "clave_idempotencia", nullable = false, unique = true, length = 80)
    private String claveIdempotencia;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "venta_id")
    private Ventas venta;

    @Column(nullable = false, length = 30)
    private String tipo;

    @Column(nullable = false, length = 254)
    private String destinatario;

    @Column(name = "nombre_destinatario", length = 150)
    private String nombreDestinatario;

    @Column(nullable = false, length = 200)
    private String asunto;

    @Lob
    @Column(name = "contenido_html", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String contenidoHtml;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EstadoNotificacion estado;

    @Column(length = 20)
    private String proveedor;

    // identificador que devuelve el proveedor (Brevo messageId): permite consultar la entrega
    @Column(name = "mensaje_id", length = 200)
    private String mensajeId;

    private int intentos;

    @Column(name = "ultimo_error", length = 500)
    private String ultimoError;

    @Column(name = "proximo_intento")
    private LocalDateTime proximoIntento;

    // replica que la tiene reservada y hasta cuando (si esa replica cae, otra la retoma)
    @Column(name = "reservada_por", length = 80)
    private String reservadaPor;

    @Column(name = "reservada_hasta")
    private LocalDateTime reservadaHasta;

    @Column(name = "creada_en", nullable = false)
    private LocalDateTime creadaEn;

    @Column(name = "enviada_en")
    private LocalDateTime enviadaEn;

    @Column(name = "entregada_en")
    private LocalDateTime entregadaEn;

    @Column(name = "abierta_en")
    private LocalDateTime abiertaEn;

    @Column(name = "actualizada_en")
    private LocalDateTime actualizadaEn;

    @OneToMany(mappedBy = "notificacion", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("fecha ASC, id ASC")
    private List<NotificacionEvento> eventos = new ArrayList<>();
}
