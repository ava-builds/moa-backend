# Used by Render to build and run the server.
FROM gradle:9.1.0-jdk21 AS build
WORKDIR /app
COPY . .
RUN gradle installDist --no-daemon

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/build/install/moa-backend /app
CMD ["/app/bin/moa-backend"]
