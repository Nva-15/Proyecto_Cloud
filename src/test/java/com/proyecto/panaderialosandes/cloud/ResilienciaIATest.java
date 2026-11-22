package com.proyecto.panaderialosandes.cloud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.proyecto.panaderialosandes.dto.AsistenteDto;
import com.proyecto.panaderialosandes.services.AsistenteIAService;
import com.proyecto.panaderialosandes.services.PromptsAsistente.Modo;
import com.proyecto.panaderialosandes.services.ia.GeminiProveedor;
import com.proyecto.panaderialosandes.services.ia.GroqProveedor;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

// patrones Circuit Breaker + Failover sobre el proveedor externo de IA (sin llamar a internet)
class ResilienciaIATest {

    private static final List<AsistenteDto.Mensaje> HISTORIAL = List.of(new AsistenteDto.Mensaje("usuario", "hola"));
    private static final AsistenteDto.Respuesta CAIDO =
            AsistenteDto.Respuesta.error("No se pudo conectar con el servicio de IA. Revisa la conexion.");

    private GroqProveedor groq;
    private GeminiProveedor gemini;

    @BeforeEach
    void preparar() {
        groq = mock(GroqProveedor.class);
        gemini = mock(GeminiProveedor.class);
        when(groq.nombre()).thenReturn("Groq");
        when(gemini.nombre()).thenReturn("Gemini");
        when(groq.estaConfigurado()).thenReturn(true);
    }

    @Test
    void elCircuitoSeAbreTrasFallasSeguidasYDejaDeLlamarAlProveedor() {
        when(gemini.estaConfigurado()).thenReturn(false);
        when(groq.responder(any(), any())).thenReturn(CAIDO);
        AsistenteIAService servicio = new AsistenteIAService(groq, gemini, "groq", 50, 60, new SimpleMeterRegistry());

        for (int i = 0; i < 4; i++) {
            servicio.responder(Modo.CHAT, HISTORIAL);
        }
        assertEquals(CircuitBreaker.State.OPEN, servicio.estadoCircuito("groq"));

        // con el circuito abierto se responde al instante sin esperar al servicio caido
        AsistenteDto.Respuesta r = servicio.responder(Modo.CHAT, HISTORIAL);
        assertFalse(r.exito());
        assertTrue(r.texto().contains("circuito abierto"));
        verify(groq, times(4)).responder(any(), any());
    }

    @Test
    void siElPrincipalFallaSeUsaElProveedorDeRespaldo() {
        when(gemini.estaConfigurado()).thenReturn(true);
        when(groq.responder(any(), any())).thenReturn(CAIDO);
        when(gemini.responder(any(), any())).thenReturn(AsistenteDto.Respuesta.ok("Respuesta de Gemini", List.of()));
        AsistenteIAService servicio = new AsistenteIAService(groq, gemini, "groq", 50, 60, new SimpleMeterRegistry());

        AsistenteDto.Respuesta r = servicio.responder(Modo.CHAT, HISTORIAL);
        assertTrue(r.exito());
        assertEquals("Respuesta de Gemini", r.texto());
    }

    @Test
    void losErroresDelUsuarioNoAbrenElCircuito() {
        when(gemini.estaConfigurado()).thenReturn(false);
        when(groq.responder(any(), any())).thenReturn(AsistenteDto.Respuesta.error("Escribe una pregunta para el asistente."));
        AsistenteIAService servicio = new AsistenteIAService(groq, gemini, "groq", 50, 60, new SimpleMeterRegistry());

        for (int i = 0; i < 10; i++) {
            servicio.responder(Modo.CHAT, HISTORIAL);
        }
        assertEquals(CircuitBreaker.State.CLOSED, servicio.estadoCircuito("groq"));
    }
}
