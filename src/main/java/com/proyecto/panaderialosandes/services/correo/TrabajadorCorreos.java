package com.proyecto.panaderialosandes.services.correo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Trabajador en segundo plano: corre en CADA replica. Las replicas compiten por los correos pendientes
// (consumidores competidores); la reserva atomica garantiza que cada correo lo envia una sola.
// Se desactiva con app.correo.trabajador.habilitado=false (las pruebas lo invocan a mano).
@Component
@ConditionalOnProperty(name = "app.correo.trabajador.habilitado", havingValue = "true", matchIfMissing = true)
public class TrabajadorCorreos {

    private static final Logger logger = LoggerFactory.getLogger(TrabajadorCorreos.class);

    private final NotificacionService notificaciones;

    public TrabajadorCorreos(NotificacionService notificaciones) {
        this.notificaciones = notificaciones;
    }

    @Scheduled(initialDelayString = "${app.correo.trabajador.retraso-inicial-ms:15000}",
            fixedDelayString = "${app.correo.trabajador.intervalo-ms:5000}")
    public void enviarPendientes() {
        try {
            notificaciones.procesarPendientes(20);
        } catch (RuntimeException e) {
            logger.warn("Trabajador de correos: {}", e.getMessage());
        }
    }

    @Scheduled(initialDelayString = "${app.correo.trabajador.retraso-inicial-ms:15000}",
            fixedDelayString = "${app.correo.seguimiento-ms:60000}")
    public void consultarEntregas() {
        try {
            notificaciones.actualizarEntregas(50);
        } catch (RuntimeException e) {
            logger.warn("Seguimiento de entregas: {}", e.getMessage());
        }
    }

    @Scheduled(initialDelay = 5000, fixedDelay = 15000)
    public void metricas() {
        try {
            notificaciones.refrescarMetricas();
        } catch (RuntimeException e) {
            logger.debug("Metricas de correos: {}", e.getMessage());
        }
    }
}
