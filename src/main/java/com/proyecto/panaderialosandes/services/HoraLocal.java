package com.proyecto.panaderialosandes.services;

import java.time.LocalDateTime;
import java.time.ZoneId;

// hora oficial del negocio (Peru). Los contenedores y servidores cloud suelen estar en UTC,
// por eso las fechas de ventas y reportes se calculan siempre con esta zona.
public final class HoraLocal {

    public static final ZoneId ZONA = ZoneId.of("America/Lima");

    private HoraLocal() {
    }

    public static LocalDateTime ahora() {
        return LocalDateTime.now(ZONA);
    }
}
