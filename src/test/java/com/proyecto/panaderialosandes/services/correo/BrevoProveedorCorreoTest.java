package com.proyecto.panaderialosandes.services.correo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.proyecto.panaderialosandes.models.EstadoNotificacion;
import com.proyecto.panaderialosandes.services.correo.ProveedorCorreo.Tipo;
import com.sun.net.httpserver.HttpServer;

// integracion con la API de Brevo usando un servidor HTTP local que imita a Brevo (sin internet)
class BrevoProveedorCorreoTest {

    private HttpServer servidor;
    private BrevoProveedorCorreo brevo;
    private final AtomicReference<String> ultimaClave = new AtomicReference<>();
    private final AtomicReference<String> ultimoCuerpo = new AtomicReference<>();
    private final AtomicReference<String> ultimaConsulta = new AtomicReference<>();
    private volatile int codigoEnvio = 201;

    @BeforeEach
    void iniciar() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/v3/smtp/email", intercambio -> {
            ultimaClave.set(intercambio.getRequestHeaders().getFirst("api-key"));
            ultimoCuerpo.set(new String(intercambio.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            responder(intercambio, codigoEnvio, codigoEnvio == 201
                    ? "{\"messageId\":\"<202611221530.123@smtp-relay.mailin.fr>\"}"
                    : "{\"code\":\"invalid_parameter\",\"message\":\"email is not valid in to\"}");
        });
        servidor.createContext("/v3/smtp/statistics/events", intercambio -> {
            ultimaConsulta.set(intercambio.getRequestURI().getRawQuery());
            responder(intercambio, 200, """
                    {"events":[
                      {"email":"c@gmail.com","date":"2026-11-22T10:30:05.000-05:00","messageId":"x","event":"requests"},
                      {"email":"c@gmail.com","date":"2026-11-22T10:30:09.000-05:00","messageId":"x","event":"delivered"},
                      {"email":"c@gmail.com","date":"2026-11-22T10:41:00.000-05:00","messageId":"x","event":"opened"}]}
                    """);
        });
        servidor.start();
        brevo = new BrevoProveedorCorreo("clave-de-prueba", "proyecto.cloud.panaderia@gmail.com", "Panaderia Los Andes",
                "http://127.0.0.1:" + servidor.getAddress().getPort() + "/v3");
    }

    @AfterEach
    void detener() {
        servidor.stop(0);
    }

    private static void responder(com.sun.net.httpserver.HttpExchange intercambio, int codigo, String json) throws IOException {
        byte[] datos = json.getBytes(StandardCharsets.UTF_8);
        intercambio.getResponseHeaders().add("Content-Type", "application/json");
        intercambio.sendResponseHeaders(codigo, datos.length);
        try (OutputStream salida = intercambio.getResponseBody()) {
            salida.write(datos);
        }
    }

    @Test
    void enviaConLaApiKeyYDevuelveElMessageId() {
        var r = brevo.enviar(new ProveedorCorreo.Correo("c@gmail.com", "Cliente", "Comprobante", "<p>hola</p>", "comprobante-venta-7"));
        assertEquals(Tipo.ACEPTADO, r.tipo());
        assertEquals("<202611221530.123@smtp-relay.mailin.fr>", r.mensajeId());
        assertEquals("clave-de-prueba", ultimaClave.get());
        assertTrue(ultimoCuerpo.get().contains("\"email\":\"c@gmail.com\""));
        assertTrue(ultimoCuerpo.get().contains("proyecto.cloud.panaderia@gmail.com"));
        assertTrue(ultimoCuerpo.get().contains("comprobante-venta-7"));
    }

    @Test
    void unCorreoInvalidoEsRechazoDefinitivo() {
        codigoEnvio = 400;
        var r = brevo.enviar(new ProveedorCorreo.Correo("malo", "X", "A", "<p/>", "ref"));
        assertEquals(Tipo.RECHAZADO, r.tipo());
        assertTrue(r.detalle().contains("email is not valid"));
    }

    @Test
    void lasFallasDelServicioSonTemporales() {
        codigoEnvio = 503;
        assertEquals(Tipo.ERROR_TEMPORAL, brevo.enviar(new ProveedorCorreo.Correo("c@gmail.com", "X", "A", "<p/>", "r")).tipo());
        assertEquals(Tipo.ERROR_TEMPORAL, BrevoProveedorCorreo.clasificar(401, "unauthorized").tipo());
        assertEquals(Tipo.ERROR_TEMPORAL, BrevoProveedorCorreo.clasificar(429, "too many").tipo());
        servidor.stop(0);
        assertEquals(Tipo.ERROR_TEMPORAL,
                brevo.enviar(new ProveedorCorreo.Correo("c@gmail.com", "X", "A", "<p/>", "r")).tipo(), "sin conexion");
    }

    @Test
    void consultaLosEventosDeEntregaDeEseMensaje() {
        List<ProveedorCorreo.EventoEntrega> eventos = brevo.consultarEventos("<202611221530.123@smtp-relay.mailin.fr>");
        // codificado una sola vez: al decodificar se obtiene exactamente el messageId original
        assertTrue(java.net.URLDecoder.decode(ultimaConsulta.get(), StandardCharsets.UTF_8)
                .contains("messageId=<202611221530.123@smtp-relay.mailin.fr>"), ultimaConsulta.get());
        assertTrue(!ultimaConsulta.get().contains("%25"), "no debe estar codificado dos veces");
        assertEquals(2, eventos.size()); // "requests" no cambia el estado
        assertEquals(EstadoNotificacion.ENTREGADO, eventos.get(0).estado());
        assertEquals(EstadoNotificacion.ABIERTO, eventos.get(1).estado());
        assertEquals(10, eventos.get(0).fecha().getHour());
        assertEquals(EstadoNotificacion.REBOTADO, BrevoProveedorCorreo.estadoDeEvento("hardBounces"));
        assertEquals(EstadoNotificacion.REBOTE_TEMPORAL, BrevoProveedorCorreo.estadoDeEvento("softBounces"));
        assertEquals(EstadoNotificacion.BLOQUEADO, BrevoProveedorCorreo.estadoDeEvento("blocked"));
    }
}
