package com.proyecto.panaderialosandes.config;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import com.proyecto.panaderialosandes.models.Categorias;
import com.proyecto.panaderialosandes.models.Usuarios;
import com.proyecto.panaderialosandes.repositorios.CategoriaRepository;
import com.proyecto.panaderialosandes.repositorios.UsuarioRepository;
import com.proyecto.panaderialosandes.services.UsuarioService;

// carga los datos minimos para que el sistema funcione en una base de datos nueva (por ejemplo en la nube).
// Con varias replicas arrancando a la vez, todas verian la base vacia y crearian el administrador repetido.
// Para evitarlo se usa un BLOQUEO DISTRIBUIDO en MySQL (GET_LOCK): solo una replica inicializa a la vez.
@Component
public class DataInitializer implements CommandLineRunner {

    private static final Logger logger = LoggerFactory.getLogger(DataInitializer.class);

    private final CategoriaRepository categoriaRepository;
    private final UsuarioRepository usuarioRepository;
    private final UsuarioService usuarioService;
    private final DataSource dataSource;

    @Value("${app.admin.username:admin}")
    private String adminUsername;

    @Value("${app.admin.nombre:Administrador}")
    private String adminNombre;

    @Value("${app.admin.password:}")
    private String adminPassword;

    public DataInitializer(CategoriaRepository categoriaRepository, UsuarioRepository usuarioRepository,
            UsuarioService usuarioService, DataSource dataSource) {
        this.dataSource = dataSource;
        this.categoriaRepository = categoriaRepository;
        this.usuarioRepository = usuarioRepository;
        this.usuarioService = usuarioService;
    }

    @Override
    public void run(String... args) throws Exception {
        // el bloqueo pertenece a la conexion: se mantiene abierta hasta terminar la inicializacion
        try (Connection conexion = dataSource.getConnection()) {
            boolean bloqueado = bloquear(conexion);
            try {
                inicializar();
            } finally {
                if (bloqueado) {
                    ejecutar(conexion, "SELECT RELEASE_LOCK('panaderia_inicializacion')");
                }
            }
        }
    }

    // GET_LOCK existe en MySQL; en H2 (pruebas) no, y ahi no hace falta porque hay una sola instancia
    private boolean bloquear(Connection conexion) {
        try {
            boolean ok = ejecutar(conexion, "SELECT GET_LOCK('panaderia_inicializacion', 60)");
            logger.info("Bloqueo de inicializacion {}", ok ? "obtenido" : "no obtenido (tiempo agotado)");
            return ok;
        } catch (Exception e) {
            logger.debug("Base de datos sin GET_LOCK: se inicializa sin bloqueo");
            return false;
        }
    }

    private static boolean ejecutar(Connection conexion, String sql) throws Exception {
        try (PreparedStatement ps = conexion.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() && rs.getInt(1) == 1;
        }
    }

    private void inicializar() {
        // las categorias se usan con id 1, 2 y 3 en los formularios
        if (categoriaRepository.count() == 0) {
            for (String nombre : List.of("Panes", "Tortas", "Pasteles")) {
                Categorias categoria = new Categorias();
                categoria.setNombre(nombre);
                categoriaRepository.save(categoria);
            }
            logger.info("Categorias iniciales creadas");
        }

        if (usuarioRepository.count() == 0) {
            if (adminPassword == null || adminPassword.isBlank()) {
                logger.warn("No hay usuarios y no se definio ADMIN_PASSWORD: no se creo el administrador inicial");
                return;
            }
            Usuarios admin = new Usuarios();
            admin.setNombre(adminNombre);
            admin.setUsername(adminUsername);
            admin.setPassword(adminPassword);
            admin.setRol("ADMIN");
            usuarioService.guardarUsuario(admin);
            logger.info("Administrador inicial '{}' creado", adminUsername);
        }
    }
}
