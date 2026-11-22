package com.proyecto.panaderialosandes.controllers;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.proyecto.panaderialosandes.models.Usuarios;

// pruebas del rediseno: cada rol ve solo lo que le corresponde y las pantallas nuevas responden
@SpringBootTest
@AutoConfigureMockMvc
class VistasPorRolTest {

    @Autowired
    private MockMvc mockMvc;

    private static Usuarios usuario(String username, String rol) {
        Usuarios u = new Usuarios();
        u.setId(99);
        u.setNombre("Prueba " + rol);
        u.setUsername(username);
        u.setPassword("x");
        u.setRol(rol);
        u.setEstado("activo");
        return u;
    }

    @Test
    void administradorVeMenuCompletoYMontosEnElInicio() throws Exception {
        mockMvc.perform(get("/principal/inicio").with(user(usuario("jefa", "admin"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Ventas de hoy")))
                .andExpect(content().string(containsString("Ventas de los últimos 7 días")))
                .andExpect(content().string(containsString("hora de Perú")))
                .andExpect(content().string(containsString("Productos vendidos hoy")))
                .andExpect(content().string(containsString("/principal/listar_usuarios")))
                .andExpect(content().string(containsString("Instancia que atiende")))
                .andExpect(content().string(containsString("id=\"asistenteFlotante\"")))
                .andExpect(content().string(containsString("/js/asistente-flotante.js")))
                .andExpect(content().string(containsString("/principal/reporte_venta")))
                .andExpect(content().string(containsString("/info/manual-administrador.pdf")))
                .andExpect(content().string(not(containsString("/info/manual-vendedor.pdf"))));
    }

    @Test
    void vendedorNoVeMontosNiOpcionesDeAdministracion() throws Exception {
        mockMvc.perform(get("/principal/inicio").with(user(usuario("vende", "vendedor"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Unidades vendidas hoy")))
                .andExpect(content().string(containsString("Productos vendidos hoy")))
                .andExpect(content().string(containsString("hora de Perú")))
                .andExpect(content().string(containsString("/principal/venta")))
                .andExpect(content().string(not(containsString("Ventas de hoy"))))
                .andExpect(content().string(not(containsString("/principal/listar_usuarios"))))
                .andExpect(content().string(not(containsString("/principal/reporte_venta"))))
                .andExpect(content().string(not(containsString("/api/reportes/productos/excel"))))
                .andExpect(content().string(containsString("/info/manual-vendedor.pdf")))
                .andExpect(content().string(not(containsString("/info/manual-administrador.pdf"))));
    }

    @Test
    void cadaRolDescargaSuManual() throws Exception {
        mockMvc.perform(get("/info/manual-vendedor.pdf").with(user("vende").roles("VENDEDOR")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/info/manual-administrador.pdf").with(user("vende").roles("VENDEDOR")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/info/manual-administrador.pdf").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
    }

    @Test
    void vendedorVeProductosSinBotonDeNuevo() throws Exception {
        mockMvc.perform(get("/principal/productos").with(user(usuario("vende", "vendedor"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"busqueda\"")))
                .andExpect(content().string(not(containsString("href=\"/productos/nuevo\""))));
    }

}
