# syntax=docker/dockerfile:1.7
# Build: docker build -t millos-app . (Cloud Build uses the same file)
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY millos-domain/pom.xml millos-domain/
COPY millos-edge/pom.xml millos-edge/
COPY millos-app/pom.xml millos-app/
RUN --mount=type=cache,target=/root/.m2 mvn -q -B dependency:go-offline -pl millos-app -am
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -pl millos-app -am package -DskipITs \
 && java -Djarmode=layertools -jar millos-app/target/millos-app-*.jar extract --destination /layers

FROM gcr.io/distroless/java21-debian12:nonroot
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseZGC -XX:+ZGenerational"
EXPOSE 8080
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
