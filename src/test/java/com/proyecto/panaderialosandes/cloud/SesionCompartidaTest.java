package com.proyecto.panaderialosandes.cloud;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.session.SessionRepository;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;

// las replicas no guardan la sesion en su memoria: la guardan en la base de datos (patron sin estado).
// Si esta prueba falla, el login se perderia cada vez que el balanceador cambia de replica.
@SpringBootTest
class SesionCompartidaTest {

    @Autowired
    private SessionRepository<?> repositorioDeSesiones;

    @Test
    void laSesionHttpSeGuardaEnLaBaseDeDatos() {
        assertInstanceOf(JdbcIndexedSessionRepository.class, repositorioDeSesiones);
    }
}
