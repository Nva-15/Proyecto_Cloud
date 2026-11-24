# =====================================================================
#  Panaderia Los Andes - asistente para levantar y operar el sistema (Windows)
#  Uso: doble clic en panaderia.cmd (raiz del proyecto) y elegir una opcion del menu,
#       o desde PowerShell:  .\panaderia.cmd levantar | workbench | tunel | estado | demo | reparar | apagar
#  Requisitos: Docker Desktop abierto. Para la opcion "demo" tambien Git for Windows (Git Bash).
# =====================================================================
param([string]$Accion = '')

$Raiz = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $Raiz

$ArchivosBase  = @('-f', 'docker-compose.yml')
$ArchivosAdmin = @('-f', 'docker-compose.yml', '-f', 'docker-compose.admin.yml')

function Titulo([string]$t) { Write-Host ''; Write-Host "== $t" -ForegroundColor Cyan }
function Ok([string]$t)     { Write-Host "  [OK] $t" -ForegroundColor Green }
function Aviso([string]$t)  { Write-Host "  [!]  $t" -ForegroundColor Yellow }
function Falla([string]$t)  { Write-Host "  [X]  $t" -ForegroundColor Red }

function Leer-Env([string]$clave, [string]$defecto) {
    if (Test-Path -LiteralPath '.env') {
        $linea = Get-Content -LiteralPath '.env' | Where-Object { $_ -match "^\s*$clave\s*=" } | Select-Object -First 1
        if ($linea) {
            $valor = ($linea -split '=', 2)[1].Trim()
            if ($valor) { return $valor }
        }
    }
    return $defecto
}

function Verificar-Docker {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        Falla 'Docker no esta instalado. Instala Docker Desktop: https://www.docker.com/products/docker-desktop/'
        return $false
    }
    docker info *> $null
    if ($LASTEXITCODE -ne 0) {
        Falla 'Docker Desktop no esta abierto. Abrelo, espera la ballena en verde y vuelve a intentar.'
        return $false
    }
    return $true
}

function Preparar-Env {
    if (-not (Test-Path -LiteralPath '.env')) {
        Copy-Item -LiteralPath '.env.example' -Destination '.env'
        Ok 'Se creo el archivo .env a partir de .env.example'
    }
}

# Si las bases de datos ya estan publicadas para Workbench (3307), se siguen usando los dos archivos:
# asi ninguna opcion del menu vuelve a crear las bases sin ese acceso.
function Archivos-Actuales {
    $puertos = docker compose ps db-primaria --format '{{.Ports}}' 2>$null
    if ("$puertos" -match '3307') { return $ArchivosAdmin }
    return $ArchivosBase
}

function Mysql([string]$servicio, [string]$sql) {
    $clave = Leer-Env 'MYSQL_ROOT_PASSWORD' 'root_cambiar'
    docker compose exec -T -e "MYSQL_PWD=$clave" $servicio mysql -uroot -N -B -e $sql
}

function Esperar-Sano {
    Titulo 'Esperando a que el sistema este listo (hasta 4 minutos)'
    $limite = (Get-Date).AddMinutes(4)
    $estados = @()
    while ((Get-Date) -lt $limite) {
        $estados = @(docker compose ps app db-primaria db-replica balanceador --format '{{.Name}} {{.Health}}')
        $pendientes = @($estados | Where-Object { ($_ -notmatch ' healthy$') })
        if ($estados.Count -ge 5 -and $pendientes.Count -eq 0) {
            Write-Host ''
            Ok 'Aplicacion (2 replicas), balanceador y bases de datos: healthy'
            return $true
        }
        Write-Host '.' -NoNewline
        Start-Sleep -Seconds 5
    }
    Write-Host ''
    Aviso 'Todavia no todo esta healthy:'
    $estados | ForEach-Object { Write-Host "       $_" }
    Aviso 'Revisa con:  docker compose logs app --tail 80'
    return $false
}

function Revisar-BD {
    Titulo 'Revisando las bases de datos'
    $solo = "$(Mysql 'db-primaria' 'SELECT @@read_only + @@super_read_only')".Trim()
    if ($solo -eq '') {
        Falla 'No se pudo consultar la primaria (revisa MYSQL_ROOT_PASSWORD en .env)'
    } elseif ($solo -ne '0') {
        Aviso 'La primaria estaba en SOLO LECTURA (la app daria error 500): se corrige'
        Mysql 'db-primaria' 'SET PERSIST super_read_only = OFF; SET PERSIST read_only = OFF;' | Out-Null
        Ok 'La primaria vuelve a aceptar escrituras'
    } else {
        Ok 'Primaria: acepta escrituras'
    }

    $estado = Mysql 'db-replica' 'SHOW REPLICA STATUS\G'
    $io  = ($estado | Select-String 'Replica_IO_Running:\s*(\S+)' | Select-Object -First 1)
    $sql = ($estado | Select-String 'Replica_SQL_Running:\s*(\S+)' | Select-Object -First 1)
    $io  = if ($io)  { $io.Matches[0].Groups[1].Value }  else { 'sin configurar' }
    $sql = if ($sql) { $sql.Matches[0].Groups[1].Value } else { 'sin configurar' }
    if ($io -eq 'Yes' -and $sql -eq 'Yes') {
        Ok 'Replica: copiando de la primaria (IO = Yes, SQL = Yes)'
        return $true
    }
    Aviso "Replica detenida (IO = $io, SQL = $sql). Usa la opcion 'Reparar base de datos'."
    return $false
}

function Mostrar-Urls {
    $puerto = Leer-Env 'PUERTO_PUBLICO' '80'
    $app = if ($puerto -eq '80') { 'http://localhost' } else { "http://localhost:$puerto" }
    Titulo 'Direcciones'
    Write-Host "  Aplicacion   $app            (admin / Admin123!)"
    Write-Host '  Grafana      http://localhost:3000  (admin / Grafana123!)'
    Write-Host '  Prometheus   http://localhost:9090'
    Write-Host '  Mailpit      http://localhost:8025'
    $puertos = docker compose ps db-primaria --format '{{.Ports}}' 2>$null
    if ("$puertos" -match '3307') {
        Write-Host '  Workbench    127.0.0.1:3307 (primaria) y 127.0.0.1:3308 (replica), usuario root'
    }
}

function Levantar([string[]]$archivos) {
    if (-not (Verificar-Docker)) { return }
    Preparar-Env
    Titulo 'Descargando imagenes, construyendo la aplicacion y levantando (la primera vez 5-10 min)'
    docker compose @archivos up -d --build
    if ($LASTEXITCODE -ne 0) {
        Falla 'No se pudo levantar el sistema.'
        Aviso 'Si dice "port is already allocated": cierra XAMPP/IIS o pon PUERTO_PUBLICO=8080 en .env'
        Aviso 'Si la descarga se corto (EOF / timeout): vuelve a elegir la misma opcion, continua donde quedo'
        return
    }
    Esperar-Sano | Out-Null
    Revisar-BD | Out-Null
    Mostrar-Urls
}

function Publicar-Tunel {
    if (-not (Verificar-Docker)) { return }
    $balanceador = docker compose ps balanceador --status running -q
    if (-not $balanceador) { Falla 'Primero levanta el sistema (opcion 1 o 2).'; return }
    Titulo 'Publicando en Internet con Cloudflare (HTTPS)'
    # --no-deps: no toca el resto de servicios (evita recrear las bases de datos)
    docker compose --profile tunel up -d --no-deps tunel
    $url = $null
    for ($i = 0; $i -lt 30 -and -not $url; $i++) {
        Start-Sleep -Seconds 2
        $logs = (docker compose --profile tunel logs tunel 2>&1 | Out-String)
        $m = [regex]::Matches($logs, 'https://[a-z0-9-]+\.trycloudflare\.com')
        if ($m.Count -gt 0) { $url = $m[$m.Count - 1].Value }
    }
    if (-not $url) { Falla 'No se obtuvo la URL. Revisa: docker compose --profile tunel logs tunel'; return }
    Write-Host ''
    Write-Host "  URL publica:  $url" -ForegroundColor Green
    try { Set-Clipboard -Value $url; Ok 'Copiada al portapapeles' } catch { }
    Aviso 'La URL funciona mientras esta PC y Docker esten encendidos. Cambia cada vez que se reinicia el tunel.'
}

function Estado {
    if (-not (Verificar-Docker)) { return }
    Titulo 'Contenedores'
    docker compose --profile tunel ps --format 'table {{.Service}}\t{{.Status}}\t{{.Ports}}'
    Revisar-BD | Out-Null
    Mostrar-Urls
}

function Demo-Failover {
    if (-not (Verificar-Docker)) { return }
    $bash = @("$env:ProgramFiles\Git\bin\bash.exe", "${env:ProgramFiles(x86)}\Git\bin\bash.exe") |
        Where-Object { $_ -and (Test-Path -LiteralPath $_) } | Select-Object -First 1
    if (-not $bash) { Falla 'Se necesita Git for Windows (Git Bash): https://git-scm.com/download/win'; return }
    Titulo 'Demo de caida de una replica'
    Write-Host '  Abre Grafana (se abre solo) con rango "Last 15 minutes" y actualizacion 5s.'
    Write-Host '  Mira: Replicas sanas 2 -> 1 -> 2 y Errores 5xx en 0 %.'
    Start-Process 'http://localhost:3000'
    Start-Sleep -Seconds 3
    $puerto = Leer-Env 'PUERTO_PUBLICO' '80'
    $env:URL = if ($puerto -eq '80') { 'http://localhost' } else { "http://localhost:$puerto" }
    & $bash 'scripts/demo-failover.sh'
}

function Reparar {
    if (-not (Verificar-Docker)) { return }
    $replicaOk = Revisar-BD
    if ($replicaOk) { Ok 'No hay nada que reparar.'; return }
    Write-Host ''
    Aviso 'Se reconstruira la REPLICA: se borran solo sus datos y vuelve a copiar todo desde la primaria.'
    $r = Read-Host '  Escribe SI para continuar'
    if ($r -ne 'SI') { Aviso 'Cancelado.'; return }
    $archivos = Archivos-Actuales
    docker compose stop db-replica respaldo
    docker compose rm -f db-replica
    docker volume rm panaderia-cloud_datos-replica
    docker compose @archivos up -d
    Esperar-Sano | Out-Null
    Revisar-BD | Out-Null
}

function Apagar {
    if (-not (Verificar-Docker)) { return }
    Titulo 'Apagando el sistema (los datos se conservan)'
    docker compose --profile tunel stop
    Ok 'Apagado. Para volver a encender usa la opcion 1 o 2.'
}

function Ejecutar([string]$a) {
    switch ($a) {
        { $_ -in '1', 'levantar' }  { Levantar (Archivos-Actuales); break }
        { $_ -in '2', 'workbench' } { Levantar $ArchivosAdmin; break }
        { $_ -in '3', 'tunel' }     { Publicar-Tunel; break }
        { $_ -in '4', 'estado' }    { Estado; break }
        { $_ -in '5', 'demo' }      { Demo-Failover; break }
        { $_ -in '6', 'reparar' }   { Reparar; break }
        { $_ -in '7', 'apagar' }    { Apagar; break }
        default { Aviso "Opcion no valida: $a" }
    }
}

if ($Accion) { Ejecutar $Accion.ToLower(); exit }

while ($true) {
    Write-Host ''
    Write-Host '=============================================' -ForegroundColor DarkYellow
    Write-Host '   Panaderia Los Andes - Sistema en Docker' -ForegroundColor DarkYellow
    Write-Host '=============================================' -ForegroundColor DarkYellow
    Write-Host '  1  Levantar el sistema'
    Write-Host '  2  Levantar con acceso para MySQL Workbench (3307 / 3308)'
    Write-Host '  3  Publicar en Internet con Cloudflare (URL HTTPS)'
    Write-Host '  4  Ver estado y verificar'
    Write-Host '  5  Demo: caida de una replica (ver en Grafana)'
    Write-Host '  6  Reparar base de datos (solo lectura / replica detenida)'
    Write-Host '  7  Apagar (conserva los datos)'
    Write-Host '  0  Salir'
    $op = Read-Host 'Elige una opcion'
    if ($op -eq '0' -or $op -eq '') { break }
    Ejecutar $op
}
