package com.proyecto.panaderialosandes.cloud;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

// health checks (liveness/readiness) para el balanceador y Kubernetes, y metricas para Prometheus
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
class ObservabilidadTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void lasSondasDeSaludRespondenSinIniciarSesion() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void prometheusExponeMetricasDeJvmHttpBaseDeDatosYCircuitBreaker() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("jvm_memory_used_bytes")))
                .andExpect(content().string(containsString("hikaricp_connections_active")))
                .andExpect(content().string(containsString("resilience4j_circuitbreaker_state")));
    }

    @Test
    void elRestoDeLaApiSigueProtegida() throws Exception {
        mockMvc.perform(get("/actuator/env")).andExpect(status().is3xxRedirection());
    }
}
