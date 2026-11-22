package com.proyecto.panaderialosandes.models;

// ciclo de vida de un correo (trazabilidad de punta a punta)
public enum EstadoNotificacion {
    PENDIENTE("Pendiente", false),            // en la bandeja de salida (outbox), aun no enviado
    ENVIANDO("Enviando", false),              // una replica lo reservo y lo esta enviando
    ERROR("Error temporal", false),           // el proveedor fallo (caido, sin red, limite): se reintenta
    ENVIADO("Enviado", false),                // el proveedor lo acepto; esperando confirmacion de entrega
    REBOTE_TEMPORAL("Rebote temporal", false),// buzon lleno / servidor ocupado: el proveedor reintenta
    ENTREGADO("Entregado", false),            // llego al servidor de correo del cliente
    ABIERTO("Abierto", true),                 // el cliente lo abrio (aproximado)
    REBOTADO("Rebotado", true),               // el buzon no existe (rebote definitivo)
    BLOQUEADO("Bloqueado", true),             // el proveedor lo bloqueo (lista negra, spam)
    RECHAZADO("Rechazado", true),             // el proveedor rechazo la solicitud (correo invalido, datos)
    DESCARTADO("Descartado", true),           // formato de correo invalido: no se envio
    FALLIDO("Fallido", true);                 // se agotaron los reintentos

    private final String etiqueta;
    private final boolean finalizado;

    EstadoNotificacion(String etiqueta, boolean finalizado) {
        this.etiqueta = etiqueta;
        this.finalizado = finalizado;
    }

    public String getEtiqueta() {
        return etiqueta;
    }

    // estados definitivos: ya no se envia ni se consulta al proveedor
    public boolean isFinalizado() {
        return finalizado;
    }

    public boolean isProblema() {
        return this == REBOTADO || this == BLOQUEADO || this == RECHAZADO || this == DESCARTADO
                || this == FALLIDO || this == ERROR;
    }
}
