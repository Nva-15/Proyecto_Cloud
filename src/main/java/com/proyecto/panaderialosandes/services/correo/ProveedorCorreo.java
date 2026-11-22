package com.proyecto.panaderialosandes.services.correo;

import java.time.LocalDateTime;
import java.util.List;

import com.proyecto.panaderialosandes.models.EstadoNotificacion;

// proveedor que envia los correos (Brevo en produccion, SMTP/Mailpit en pruebas locales)
public interface ProveedorCorreo {

    String nombre();

    boolean estaConfigurado();

    ResultadoEnvio enviar(Correo correo);

    // eventos de entrega posteriores al envio (entregado, rebotado, abierto...). Vacio si no los informa.
    default List<EventoEntrega> consultarEventos(String mensajeId) {
        return List.of();
    }

    // true si el proveedor informa la entrega despues; false si aceptar = entregar (SMTP local)
    default boolean informaEntrega() {
        return false;
    }

    record Correo(String destinatario, String nombreDestinatario, String asunto, String html, String referencia) {
    }

    enum Tipo { ACEPTADO, ERROR_TEMPORAL, RECHAZADO }

    record ResultadoEnvio(Tipo tipo, String mensajeId, String detalle) {
        public static ResultadoEnvio aceptado(String mensajeId) {
            return new ResultadoEnvio(Tipo.ACEPTADO, mensajeId, null);
        }

        public static ResultadoEnvio errorTemporal(String detalle) {
            return new ResultadoEnvio(Tipo.ERROR_TEMPORAL, null, detalle);
        }

        public static ResultadoEnvio rechazado(String detalle) {
            return new ResultadoEnvio(Tipo.RECHAZADO, null, detalle);
        }
    }

    record EventoEntrega(String evento, EstadoNotificacion estado, LocalDateTime fecha, String detalle) {
    }
}
