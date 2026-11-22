// Pandito: asistente virtual flotante disponible en todas las pantallas.
//  - La conversacion se guarda en sessionStorage: se conserva al cambiar de pagina.
//  - Las respuestas se muestran con formato (tablas, listas, negritas) escapando todo el texto.
//  - Cualquier boton con data-pandito-modo / data-pandito-pregunta (por ejemplo en "Accesos rapidos")
//    abre el chat y envia esa consulta directamente.
(function () {
    const CLAVE = 'pandito-conversacion';
    const BIENVENIDA = '¡Hola! Soy Pandito 🥐. Pregúntame por las ventas o el inventario.';
    const NOMBRES_HERRAMIENTAS = { consultar_ventas: 'ventas', consultar_inventario: 'inventario', consultar_cliente: 'clientes' };
    const TEXTO_MODO = {
        PLAN_PRODUCCION: 'Prepara el plan de producción de mañana',
        PROMOCION: 'Crea la promoción del día para redes'
    };

    function iniciar() {
        const raiz = document.getElementById('asistenteFlotante');
        if (!raiz) return;
        // en la pantalla completa del asistente el boton flotante seria redundante
        if (location.pathname.startsWith('/principal/asistente')) {
            raiz.hidden = true;
            return;
        }

        const panel = raiz.querySelector('#panelAsistenteFlotante');
        const botonAbrir = raiz.querySelector('.boton-asistente-flotante');
        const conversacion = raiz.querySelector('.conversacion-asistente-flotante');
        const formulario = raiz.querySelector('.form-asistente-flotante');
        const entrada = raiz.querySelector('.entrada-asistente-flotante');
        const botonEnviar = raiz.querySelector('.enviar-asistente-flotante');

        let estado = leer() || { abierto: false, historial: [], mensajes: [], saludado: false };
        let ocupado = false;

        function leer() {
            try { return JSON.parse(sessionStorage.getItem(CLAVE)); } catch (e) { return null; }
        }
        function guardar() {
            try { sessionStorage.setItem(CLAVE, JSON.stringify(estado)); } catch (e) { /* sin almacenamiento */ }
        }

        function abrir(abierto) {
            estado.abierto = abierto;
            panel.hidden = !abierto;
            raiz.classList.toggle('panel-abierto', abierto);
            botonAbrir.setAttribute('aria-expanded', String(abierto));
            guardar();
            if (abierto) entrada.focus();
        }

        function pintar() {
            conversacion.innerHTML = '';
            agregar('respuesta', BIENVENIDA, false, false);
            estado.mensajes.forEach(m => agregar(m.tipo, m.texto, m.formato, false, m.nota));
            abrir(estado.abierto);
        }

        function agregar(tipo, texto, formato, guardarlo = true, nota) {
            const mensaje = document.createElement('div');
            mensaje.className = 'mensaje-asistente-flotante ' + tipo + (formato ? ' formato' : '');
            if (formato) {
                mensaje.innerHTML = markdownSeguro(texto);
            } else {
                mensaje.textContent = texto;
            }
            if (nota) {
                const n = document.createElement('span');
                n.className = 'nota-asistente-flotante';
                n.textContent = nota;
                mensaje.appendChild(n);
            }
            conversacion.appendChild(mensaje);
            conversacion.scrollTop = conversacion.scrollHeight;
            if (guardarlo) {
                estado.mensajes.push({ tipo: tipo, texto: texto, formato: formato, nota: nota || null });
                estado.mensajes = estado.mensajes.slice(-30);
                guardar();
            }
            return mensaje;
        }

        async function enviar(modo, texto, esAccion) {
            if (ocupado) return;
            ocupado = true;
            botonEnviar.disabled = true;
            if (esAccion) estado.historial = [];   // los modos especiales inician una conversacion nueva
            agregar('usuario', texto, false);
            if (!esAccion) estado.historial.push({ rol: 'usuario', texto: texto });
            const pendiente = agregar('respuesta', 'Consultando el sistema...', false, false);

            try {
                const respuesta = await fetch('/api/asistente/chat', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ modo: modo, mensajes: estado.historial })
                });
                if (respuesta.redirected || respuesta.status === 401) { location.href = '/login'; return; }
                const datos = await respuesta.json();
                pendiente.remove();

                if (!respuesta.ok || !datos.exito) {
                    if (!esAccion) estado.historial.pop();
                    agregar('error', datos.texto || 'No se pudo obtener respuesta.', false);
                    return;
                }
                const usadas = datos.herramientasUsadas || [];
                const nota = usadas.length
                    ? 'Datos consultados: ' + [...new Set(usadas)].map(h => NOMBRES_HERRAMIENTAS[h] || h).join(', ')
                    : null;
                if (esAccion) estado.historial.push({ rol: 'usuario', texto: texto });
                estado.historial.push({ rol: 'asistente', texto: datos.texto });
                estado.historial = estado.historial.slice(-20);
                agregar('respuesta', datos.texto, true, true, nota);
            } catch (error) {
                console.error('Error del asistente:', error);
                pendiente.remove();
                if (!esAccion) estado.historial.pop();
                agregar('error', 'No se pudo conectar con el asistente.', false);
            } finally {
                ocupado = false;
                botonEnviar.disabled = false;
                guardar();
                entrada.focus();
            }
        }

        botonAbrir.addEventListener('click', () => abrir(panel.hidden));
        raiz.querySelector('.cerrar-asistente-flotante').addEventListener('click', () => {
            abrir(false);
            botonAbrir.focus();
        });
        raiz.querySelector('.limpiar-asistente-flotante').addEventListener('click', () => {
            estado.historial = [];
            estado.mensajes = [];
            guardar();
            pintar();
        });
        formulario.addEventListener('submit', evento => {
            evento.preventDefault();
            const pregunta = entrada.value.trim();
            if (!pregunta) return;
            entrada.value = '';
            enviar('CHAT', pregunta, false);
        });

        // atajos: sugerencias del panel y botones de cualquier pantalla (p. ej. "Accesos rapidos" del inicio)
        document.addEventListener('click', evento => {
            const boton = evento.target.closest('[data-pandito-modo], [data-pandito-pregunta]');
            if (!boton) return;
            evento.preventDefault();
            abrir(true);
            if (boton.dataset.panditoModo) {
                const modo = boton.dataset.panditoModo;
                enviar(modo, TEXTO_MODO[modo] || boton.textContent.trim(), true);
            } else {
                enviar('CHAT', boton.dataset.panditoPregunta, false);
            }
        });

        // la primera vez en la sesion, Pandito se presenta unos segundos
        if (!estado.saludado && !estado.abierto) {
            raiz.classList.add('saludo');
            setTimeout(() => raiz.classList.remove('saludo'), 4500);
            estado.saludado = true;
            guardar();
        }

        pintar();
    }

    // Markdown -> HTML. Primero se escapa todo el texto, por lo que ningun dato (p. ej. el nombre
    // de un producto) puede inyectar HTML o scripts.
    function markdownSeguro(texto) {
        const escapar = s => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
        const enLinea = s => escapar(s)
            .replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
            .replace(/`([^`]+)`/g, '<code>$1</code>');
        const lineas = String(texto).split('\n');
        let html = '';
        let i = 0;
        while (i < lineas.length) {
            const linea = lineas[i];
            if (linea.trim().startsWith('|')) {
                let tabla = '<table class="table table-sm table-bordered">';
                let primera = true;
                while (i < lineas.length && lineas[i].trim().startsWith('|')) {
                    const fila = lineas[i].trim();
                    i++;
                    if (/^\|?\s*:?-{2,}/.test(fila)) continue;
                    const etiqueta = primera ? 'th' : 'td';
                    primera = false;
                    tabla += '<tr>' + fila.replace(/^\|/, '').replace(/\|$/, '').split('|')
                        .map(c => `<${etiqueta}>${enLinea(c.trim())}</${etiqueta}>`).join('') + '</tr>';
                }
                html += tabla + '</table>';
                continue;
            }
            if (/^\s*[-*] /.test(linea)) {
                html += '<ul>';
                while (i < lineas.length && /^\s*[-*] /.test(lineas[i])) {
                    html += '<li>' + enLinea(lineas[i].replace(/^\s*[-*] /, '')) + '</li>';
                    i++;
                }
                html += '</ul>';
                continue;
            }
            if (/^\s*\d+\. /.test(linea)) {
                html += '<ol>';
                while (i < lineas.length && /^\s*\d+\. /.test(lineas[i])) {
                    html += '<li>' + enLinea(lineas[i].replace(/^\s*\d+\. /, '')) + '</li>';
                    i++;
                }
                html += '</ol>';
                continue;
            }
            const titulo = linea.match(/^#{1,4} (.*)$/);
            if (titulo) {
                html += '<p><strong>' + enLinea(titulo[1]) + '</strong></p>';
            } else if (linea.trim() !== '') {
                html += '<p>' + enLinea(linea) + '</p>';
            }
            i++;
        }
        return html;
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', iniciar, { once: true });
    } else {
        iniciar();
    }
})();
