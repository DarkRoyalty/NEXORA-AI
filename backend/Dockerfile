FROM gradle:8.9-jdk17 AS build
WORKDIR /workspace/backend
COPY backend/ ./
RUN gradle installDist --no-daemon

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /workspace/backend/build/install/nexora-backend/ ./
EXPOSE 8080
ENTRYPOINT ["/app/bin/nexora-backend"]
