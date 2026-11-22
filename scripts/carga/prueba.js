// Prueba de carga con k6: simula vendedores que inician sesion y navegan el sistema.
// Escenario en rampa para observar en Grafana el aumento de CPU y el escalado horizontal.
import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE = __ENV.BASE_URL || 'http://balanceador';
const PICO = parseInt(__ENV.USUARIOS || '50');

export const options = {
  stages: [
    { duration: '30s', target: Math.round(PICO / 3) },  // calentamiento
    { duration: '2m',  target: PICO },                  // carga alta sostenida
    { duration: '1m',  target: PICO },
    { duration: '30s', target: 0 },                     // la carga baja: debe reducirse el numero de replicas
  ],
  thresholds: {
    http_req_failed: ['rate<0.01'],                     // menos de 1 % de errores (SLO)
    http_req_duration: ['p(95)<2000'],                  // p95 < 2 s
  },
};

export function setup() {
  return { usuario: __ENV.USUARIO || 'admin', clave: __ENV.CLAVE || 'Admin123!' };
}

export default function (datos) {
  const jar = http.cookieJar();
  if (!jar.cookiesForURL(BASE).SESSION) {
    const r = http.post(`${BASE}/login`, { username: datos.usuario, password: datos.clave }, { redirects: 0 });
    check(r, { 'login correcto': (x) => x.status === 302 && !String(x.headers.Location).includes('error') });
  }
  const paginas = ['/principal/inicio', '/principal/productos', '/venta/datosventas', '/principal/venta'];
  for (const p of paginas) {
    const r = http.get(`${BASE}${p}`);
    check(r, { [`${p} 200`]: (x) => x.status === 200 });
    sleep(0.3);
  }
}
