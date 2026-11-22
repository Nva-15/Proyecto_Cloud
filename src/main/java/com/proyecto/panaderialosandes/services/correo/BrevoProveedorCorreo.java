package com.proyecto.panaderialosandes.services.correo;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.proyecto.panaderialosandes.models.EstadoNotificacion;
import com.proyecto.panaderialosandes.services.HoraLocal;

// Brevo (API transaccional): envia el correo y luego permite consultar si fue entregado, abierto o rebotado.
// https://developers.brevo.com  -  POST /smtp/email   y   GET /smtp/statistics/events?messageId=...
@Component
public class BrevoProveedorCorreo implements ProveedorCorreo {

    private static final Logger logger = LoggerFactory.getLogger(BrevoProveedorCorreo.class);

    private final String apiKey;
    private final String remitente;
    private final String nombreRemitente;
    private final RestClient cliente;

    public BrevoProveedorCorreo(@Value("${app.correo.brevo.api-key:}") String apiKey,
            @Value("${app.correo.remitente:}") String remitente,
            @Value("${app.correo.nombre-remitente:Panaderia Los Andes}") String nombreRemitente,
            @Value("${app.correo.brevo.base-url:https://api.brevo.com/v3}") String baseUrl) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.remitente = remitente == null ? "" : remitente.trim();
        this.nombreRemitente = nombreRemitente;
        SimpleClientHttpRequestFactory tiempos = new SimpleClientHttpRequestFactory();
        tiempos.setConnectTimeout(5_000);
        tiempos.setReadTimeout(15_000);
        this.cliente = RestClient.builder().baseUrl(baseUrl).requestFactory(tiempos)
                .defaultHeader("api-key", this.apiKey)
                .defaultHeader("accept", "application/json")
                .build();
    }

    @Override
    public String nombre() {
        return "brevo";
    }

    @Override
    public boolean estaConfigurado() {
        return !apiKey.isEmpty() && !remitente.isEmpty();
    }

    @Override
    public boolean informaEntrega() {
        return true;
    }

    @Override
    @SuppressWarnings("unchecked")
    public ResultadoEnvio enviar(Correo correo) {
        Map<String, Object> cuerpo = Map.of(
                "sender", Map.of("name", nombreRemitente, "email", remitente),
                "to", List.of(Map.of("email", correo.destinatario(),
                        "name", correo.nombreDestinatario() == null ? correo.destinatario() : correo.nombreDestinatario())),
                "subject", correo.asunto(),
                "htmlContent", correo.html(),
                "tags", List.of("comprobante"),
                "headers", Map.of("X-Referencia", correo.referencia()));
        try {
            Map<String, Object> respuesta = cliente.post().uri("/smtp/email")
                    .header("content-type", "application/json")
                    .body(cuerpo).retrieve().body(Map.class);
            Object id = respuesta == null ? null : respuesta.get("messageId");
            if (id == null) {
                return ResultadoEnvio.errorTemporal("Brevo no devolvio messageId");
            }
            return ResultadoEnvio.aceptado(id.toString());
        } catch (RestClientResponseException e) {
            return clasificar(e.getStatusCode().value(), e.getResponseBodyAsString());
        } catch (ResourceAccessException e) {
            return ResultadoEnvio.errorTemporal("Sin conexion con Brevo: " + e.getMessage());
        } catch (RestClientException e) {
            return ResultadoEnvio.errorTemporal("Respuesta invalida de Brevo: " + e.getMessage());
        }
    }

    // 400 = la solicitud es invalida (p. ej. correo mal escrito): no tiene sentido reintentar.
    // 401/402/403/429/5xx = configuracion, saldo, limite o caida: se reintenta mas tarde.
    static ResultadoEnvio clasificar(int codigo, String cuerpo) {
        String detalle = "Brevo HTTP " + codigo + ": " + recortar(cuerpo);
        return switch (codigo) {
            case 400 -> ResultadoEnvio.rechazado(detalle);
            case 401, 403 -> ResultadoEnvio.errorTemporal(detalle
                    + " (revisar BREVO_API_KEY, su permiso 'Emails transaccionales' y en Brevo > Seguridad las IP autorizadas)");
            case 402 -> ResultadoEnvio.errorTemporal(detalle + " (sin creditos de envio en Brevo)");
            default -> ResultadoEnvio.errorTemporal(detalle);
        };
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<EventoEntrega> consultarEventos(String mensajeId) {
        try {
            // el messageId lleva < > y se codifica UNA sola vez (como variable de la plantilla de URI)
            Map<String, Object> respuesta = cliente.get()
                    .uri(u -> u.path("/smtp/statistics/events").queryParam("messageId", "{id}")
                            .queryParam("limit", 50).queryParam("sort", "asc").build(mensajeId))
                    .retrieve().body(Map.class);
            List<Map<String, Object>> eventos = respuesta == null ? null
                    : (List<Map<String, Object>>) respuesta.get("events");
            List<EventoEntrega> resultado = new ArrayList<>();
            if (eventos != null) {
                for (Map<String, Object> e : eventos) {
                    String nombre = String.valueOf(e.get("event"));
                    EstadoNotificacion estado = estadoDeEvento(nombre);
                    if (estado != null) {
                        Object motivo = e.get("reason");
                        resultado.add(new EventoEntrega(nombre, estado, fecha(e.get("date")),
                                motivo == null ? descripcion(nombre) : descripcion(nombre) + ": " + motivo));
                    }
                }
            }
            return resultado;
        } catch (RestClientException e) {
            logger.warn("No se pudieron consultar los eventos de Brevo: {}", e.getMessage());
            return List.of();
        }
    }

    // nombres de eventos de la API de estadisticas de Brevo -> estado de la notificacion
    static EstadoNotificacion estadoDeEvento(String evento) {
        return switch (evento) {
            case "delivered" -> EstadoNotificacion.ENTREGADO;
            case "opened", "uniqueOpened", "loadedByProxy", "clicks" -> EstadoNotificacion.ABIERTO;
            case "hardBounces", "bounces" -> EstadoNotificacion.REBOTADO;
            case "softBounces", "deferred" -> EstadoNotificacion.REBOTE_TEMPORAL;
            case "blocked", "spam" -> EstadoNotificacion.BLOQUEADO;
            case "invalid" -> EstadoNotificacion.RECHAZADO;
            case "error" -> EstadoNotificacion.FALLIDO;
            default -> null; // requests (solicitud registrada), unsubscribed... no cambian el estado
        };
    }

    private static String descripcion(String evento) {
        return switch (evento) {
            case "delivered" -> "Entregado al servidor del destinatario";
            case "opened", "uniqueOpened", "loadedByProxy" -> "El destinatario abrio el correo";
            case "clicks" -> "El destinatario hizo clic en el correo";
            case "hardBounces", "bounces" -> "Rebote definitivo (el buzon no existe o no acepta correo)";
            case "softBounces" -> "Rebote temporal (buzon lleno o servidor ocupado)";
            case "deferred" -> "Entrega diferida por el servidor del destinatario";
            case "blocked" -> "Bloqueado por Brevo";
            case "spam" -> "El destinatario lo marco como spam";
            case "invalid" -> "Direccion de correo invalida";
            default -> "Error del proveedor";
        };
    }

    private static LocalDateTime fecha(Object valor) {
        try {
            return OffsetDateTime.parse(String.valueOf(valor)).atZoneSameInstant(HoraLocal.ZONA).toLocalDateTime();
        } catch (DateTimeParseException e) {
            return HoraLocal.ahora();
        }
    }

    private static String recortar(String texto) {
        if (texto == null) {
            return "";
        }
        return texto.length() > 300 ? texto.substring(0, 300) : texto;
    }
}
