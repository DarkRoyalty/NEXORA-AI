FROM gradle:8.9-jdk17 AS build
WORKDIR /workspace/backend
COPY backend/ ./
RUN for attempt in 1 2 3 4 5; do gradle installDist --no-daemon && exit 0; status=$?; if [ "$attempt" -eq 5 ]; then exit "$status"; fi; sleep $((attempt * 15)); done

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /workspace/backend/build/install/nexora-backend/ ./
EXPOSE 8080
ENTRYPOINT ["/app/bin/nexora-backend"]
