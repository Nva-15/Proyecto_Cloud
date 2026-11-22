package com.proyecto.panaderialosandes.services;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.proyecto.panaderialosandes.dto.AsistenteDto;
import com.proyecto.panaderialosandes.services.PromptsAsistente.Modo;
import com.proyecto.panaderialosandes.services.ia.GeminiProveedor;
import com.proyecto.panaderialosandes.services.ia.GroqProveedor;
import com.proyecto.panaderialosandes.services.ia.ProveedorIA;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;

// Asistente de IA del sistema. Aplica dos patrones de resiliencia cloud sobre los proveedores externos:
//  - Circuit Breaker: si un proveedor falla seguido (caido, sin red, limite agotado) el circuito se ABRE
//    y durante un tiempo ya no se le envian peticiones; asi un servicio externo lento no bloquea los hilos
//    de nuestras replicas. Luego pasa a SEMI-ABIERTO y prueba unas pocas llamadas antes de cerrarse.
//  - Failover: si el proveedor principal falla o su circuito esta abierto, se usa el secundario (si tiene key).
// El estado de cada circuito se publica en Prometheus (resilience4j_circuitbreaker_state).
@Service
public class AsistenteIAService {

    private static final Logger logger = LoggerFactory.getLogger(AsistenteIAService.class);

    private final List<ProveedorIA> proveedores;
    private final CircuitBreakerRegistry circuitos;

    public AsistenteIAService(GroqProveedor groq, GeminiProveedor gemini,
            @Value("${app.ia.proveedor:auto}") String preferido,
            @Value("${app.ia.circuito.umbral-fallas:50}") float umbralFallas,
            @Value("${app.ia.circuito.segundos-abierto:60}") long segundosAbierto,
            MeterRegistry metricas) {
        ProveedorIA principal = switch (preferido == null ? "auto" : preferido.trim().toLowerCase()) {
            case "groq" -> groq;
            case "gemini" -> gemini;
            default -> groq.estaConfigurado() || !gemini.estaConfigurado() ? groq : gemini;
        };
        ProveedorIA secundario = principal == groq ? gemini : groq;
        this.proveedores = new ArrayList<>(List.of(principal));
        if (secundario.estaConfigurado()) {
            this.proveedores.add(secundario);
        }

        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(10)
                .minimumNumberOfCalls(4)
                .failureRateThreshold(umbralFallas)
                .waitDurationInOpenState(Duration.ofSeconds(segundosAbierto))
                .permittedNumberOfCallsInHalfOpenState(2)
                // los proveedores no lanzan excepciones: devuelven una respuesta de error. Solo cuentan como
                // falla las del servicio externo, no las del usuario (pregunta vacia, demasiados pasos, etc.)
                .recordResult(r -> r instanceof AsistenteDto.Respuesta resp && esFallaDelServicio(resp))
                .build();
        this.circuitos = CircuitBreakerRegistry.of(config);
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(circuitos).bindTo(metricas);
        proveedores.forEach(p -> circuitos.circuitBreaker(clave(p)));

        logger.info("Asistente de IA: proveedor principal {} ({}), respaldo: {}", principal.nombre(),
                principal.estaConfigurado() ? "configurado" : "sin API key",
                proveedores.size() > 1 ? proveedores.get(1).nombre() : "ninguno");
    }

    public boolean estaConfigurado() {
        return proveedores.get(0).estaConfigurado();
    }

    public String proveedor() {
        return proveedores.get(0).nombre();
    }

    public AsistenteDto.Respuesta responder(Modo modo, List<AsistenteDto.Mensaje> historial) {
        if (!estaConfigurado()) {
            return AsistenteDto.Respuesta.error(
                    "El asistente de IA no esta configurado. Falta la variable de entorno GROQ_API_KEY o GEMINI_API_KEY.");
        }
        AsistenteDto.Respuesta ultima = null;
        for (ProveedorIA proveedor : proveedores) {
            CircuitBreaker circuito = circuitos.circuitBreaker(clave(proveedor));
            try {
                ultima = circuito.executeSupplier(() -> proveedor.responder(modo, historial));
                if (!esFallaDelServicio(ultima)) {
                    return ultima;
                }
                logger.warn("Proveedor de IA {} fallo; se intenta el siguiente", proveedor.nombre());
            } catch (CallNotPermittedException e) {
                logger.warn("Circuito de {} ABIERTO: no se envian peticiones por ahora", proveedor.nombre());
            }
        }
        return ultima != null ? ultima
                : AsistenteDto.Respuesta.error("El servicio de IA no esta disponible en este momento (circuito abierto). "
                        + "Intenta nuevamente en un minuto; el resto del sistema funciona con normalidad.");
    }

    public CircuitBreaker.State estadoCircuito(String proveedor) {
        return circuitos.circuitBreaker(proveedor).getState();
    }

    // nombre estable del circuito (el nombre visible de Groq incluye el modelo, que puede cambiar)
    private static String clave(ProveedorIA proveedor) {
        return proveedor instanceof GeminiProveedor ? "gemini" : "groq";
    }

    // errores de infraestructura del proveedor externo (no de la pregunta del usuario)
    static boolean esFallaDelServicio(AsistenteDto.Respuesta r) {
        if (r == null || r.exito() || r.texto() == null) {
            return false;
        }
        String t = r.texto();
        return t.startsWith("No se pudo conectar") || t.startsWith("El servicio de IA")
                || t.startsWith("Se alcanzo el limite");
    }
}
