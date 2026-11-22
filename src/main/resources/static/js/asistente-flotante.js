// Asistente IA flotante: disponible desde cualquier pantalla del sistema.
// La conversacion se guarda en sessionStorage, asi se conserva al cambiar de pagina.
(function () {
    // en la pantalla completa del asistente no se muestra el boton flotante
    if (location.pathname.startsWith('/principal/asistente')) return;

    const raiz = document.getElementById('asistenteFlotante');
    if (!raiz) return;
    raiz.hidden = false;

    const boton = raiz.querySelector('.af-boton');
    const panel = raiz.querySelector('.af-panel');
    const chat = raiz.querySelector('.af-chat');
    const form = raiz.querySelector('.af-form');
    const input = form.querySelector('input');
    const enviarBtn = form.querySelector('button');
    const CLAVE = 'asistente-flotante';
    const nombres = { consultar_ventas: 'ventas', consultar_inventario: 'inventario' };
    const bienvenida = '¡Hola! Soy el asistente de Los Andes. Pregúntame por las ventas o el inventario.';

    let estado = leer() || { abierto: false, historial: [], mensajes: [] };
    let ocupado = false;

    function leer() { try { return JSON.parse(sessionStorage.getItem(CLAVE)); } catch (e) { return null; } }
    function guardar() { try { sessionStorage.setItem(CLAVE, JSON.stringify(estado)); } catch (e) { } }

    function pintar() {
        chat.innerHTML = '';
        agregar('asistente', bienvenida, false, false);
        estado.mensajes.forEach(m => agregar(m.tipo, m.contenido, m.html, false, m.nota));
        panel.classList.toggle('abierto', estado.abierto);
    }

    function agregar(tipo, contenido, esHtml, guardarlo = true, nota) {
        const msg = document.createElement('div');
        msg.className = 'af-msg ' + tipo;
        const burbuja = document.createElement('div');
        burbuja.className = 'af-burbuja';
        if (esHtml) burbuja.innerHTML = contenido; else burbuja.textContent = contenido;
        if (nota) {
            const n = document.createElement('div');
            n.className = 'af-nota';
            n.textContent = nota;
            burbuja.appendChild(n);
        }
        msg.appendChild(burbuja);
        chat.appendChild(msg);
        chat.scrollTop = chat.scrollHeight;
        if (guardarlo) {
            estado.mensajes.push({ tipo: tipo, contenido: contenido, html: esHtml, nota: nota });
            estado.mensajes = estado.mensajes.slice(-30);
            guardar();
        }
        return msg;
    }

    boton.addEventListener('click', () => {
        estado.abierto = !estado.abierto;
        panel.classList.toggle('abierto', estado.abierto);
        guardar();
        if (estado.abierto) input.focus();
    });
    raiz.querySelector('.af-cerrar').addEventListener('click', () => {
        estado.abierto = false; panel.classList.remove('abierto'); guardar();
    });
    raiz.querySelector('.af-limpiar').addEventListener('click', () => {
        estado.historial = []; estado.mensajes = []; guardar(); pintar();
    });
    form.addEventListener('submit', e => {
        e.preventDefault();
        const texto = input.value.trim();
        if (!texto) return;
        input.value = '';
        enviar('CHAT', texto, false);
    });
    raiz.querySelectorAll('.af-acciones button').forEach(b => b.addEventListener('click', () => {
        if (b.dataset.modo) { estado.historial = []; enviar(b.dataset.modo, b.textContent.trim(), true); }
        else enviar('CHAT', b.dataset.texto, false);
    }));

    async function enviar(modo, texto, esAccion) {
        if (ocupado) return;
        ocupado = true; enviarBtn.disabled = true;
        agregar('usuario', texto, false);
        if (!esAccion) estado.historial.push({ rol: 'usuario', texto: texto });
        const cargando = agregar('asistente', '<i class="fas fa-spinner fa-spin me-2"></i>Consultando el sistema...', true, false);
        try {
            const r = await fetch('/api/asistente/chat', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ modo: modo, mensajes: estado.historial })
            });
            if (r.redirected || r.status === 401 || r.status === 403) { location.href = '/login'; return; }
            const data = await r.json();
            cargando.remove();
            if (data.exito) {
                const usadas = (data.herramientasUsadas || []);
                const nota = usadas.length ? 'Datos consultados: ' + [...new Set(usadas)].map(h => nombres[h] || h).join(', ') : null;
                agregar('asistente', markdownSeguro(data.texto), true, true, nota);
                if (esAccion) estado.historial.push({ rol: 'usuario', texto: texto });
                estado.historial.push({ rol: 'asistente', texto: data.texto });
                estado.historial = estado.historial.slice(-20);
            } else {
                agregar('error', data.texto || 'No se pudo obtener respuesta.', false);
                if (!esAccion) estado.historial.pop();
            }
        } catch (err) {
            cargando.remove();
            agregar('error', 'No se pudo conectar con el servidor.', false);
            if (!esAccion) estado.historial.pop();
        } finally {
            guardar();
            ocupado = false; enviarBtn.disabled = false; input.focus();
        }
    }

    // Markdown -> HTML escapando primero todo el texto (sin inyeccion de HTML)
    function markdownSeguro(texto) {
        const esc = s => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
        const enLinea = s => esc(s).replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>').replace(/`([^`]+)`/g, '<code>$1</code>');
        const lineas = texto.split('\n');
        let html = '', i = 0;
        while (i < lineas.length) {
            const l = lineas[i];
            if (l.trim().startsWith('|')) {
                let t = '<div class="table-responsive"><table class="table table-sm table-bordered mb-2">', primera = true;
                while (i < lineas.length && lineas[i].trim().startsWith('|')) {
                    const f = lineas[i].trim(); i++;
                    if (/^\|?\s*:?-{2,}/.test(f)) continue;
                    const tag = primera ? 'th' : 'td'; primera = false;
                    t += '<tr>' + f.replace(/^\|/, '').replace(/\|$/, '').split('|').map(c => `<${tag}>${enLinea(c.trim())}</${tag}>`).join('') + '</tr>';
                }
                html += t + '</table></div>'; continue;
            }
            if (/^\s*[-*] /.test(l)) {
                html += '<ul class="mb-1 ps-3">';
                while (i < lineas.length && /^\s*[-*] /.test(lineas[i])) { html += '<li>' + enLinea(lineas[i].replace(/^\s*[-*] /, '')) + '</li>'; i++; }
                html += '</ul>'; continue;
            }
            if (/^\s*\d+\. /.test(l)) {
                html += '<ol class="mb-1 ps-3">';
                while (i < lineas.length && /^\s*\d+\. /.test(lineas[i])) { html += '<li>' + enLinea(lineas[i].replace(/^\s*\d+\. /, '')) + '</li>'; i++; }
                html += '</ol>'; continue;
            }
            const t = l.match(/^(#{1,4}) (.*)$/);
            html += t ? '<p class="fw-bold mb-1">' + enLinea(t[2]) + '</p>' : (l.trim() === '' ? '' : '<p class="mb-1">' + enLinea(l) + '</p>');
            i++;
        }
        return html;
    }

    pintar();
})();
