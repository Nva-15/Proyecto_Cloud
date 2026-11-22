# syntax=docker/dockerfile:1.7
# =====================================================================
#  Imagen del servicio "app" (Spring Boot) - Panaderia Los Andes
#  Multi-etapa: compila con Maven y ejecuta solo con el JRE (sin JDK,
#  sin Maven y sin codigo fuente), como usuario sin privilegios.
# =====================================================================

# ---------- Etapa 1: compilacion ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
# 1) primero solo el pom: la capa de dependencias se reutiliza mientras el pom no cambie
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
# 2) luego el codigo fuente
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests \
 && cp target/panaderialosandes-*.jar app.jar \
 # separa el jar en capas (dependencias / loader / aplicacion) para que al cambiar
 # el codigo solo se vuelva a subir la capa "application" (unos KB, no ~100 MB)
 && java -Djarmode=tools -jar app.jar extract --layers --destination extraido

# ---------- Etapa 2: ejecucion ----------
FROM eclipse-temurin:21-jre-alpine AS runtime
LABEL org.opencontainers.image.title="panaderia-los-andes" \
      org.opencontainers.image.description="Sistema de gestion de ventas e inventario - Servicios Cloud UTP" \
      org.opencontainers.image.source="https://github.com/nva-15/proyecto_cloud"

# usuario sin privilegios (no root) por seguridad
RUN addgroup -S -g 10001 panaderia && adduser -S -u 10001 -G panaderia -h /app panaderia
WORKDIR /app

# las capas se copian de la que menos cambia a la que mas cambia
COPY --from=build --chown=panaderia:panaderia /build/extraido/dependencies/ ./
COPY --from=build --chown=panaderia:panaderia /build/extraido/spring-boot-loader/ ./
COPY --from=build --chown=panaderia:panaderia /build/extraido/snapshot-dependencies/ ./
COPY --from=build --chown=panaderia:panaderia /build/extraido/application/ ./

USER 10001:10001
ENV PORT=8081 \
    TZ=America/Lima \
    # la JVM respeta el limite de memoria del contenedor (cgroups): heap = 75 % del limite
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"
EXPOSE 8081

# Docker marca el contenedor como "unhealthy" si la sonda de vida falla
HEALTHCHECK --interval=15s --timeout=3s --start-period=90s --retries=3 \
  CMD wget -qO- "http://127.0.0.1:${PORT}/actuator/health/liveness" > /dev/null || exit 1

# exec: Java recibe directamente SIGTERM y puede hacer el apagado ordenado
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
