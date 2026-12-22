FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -q -B dependency:go-offline -DexcludeArtifactIds=embedded-postgres,embedded-postgres-binaries-darwin-arm64v8,embedded-postgres-binaries-linux-amd64
COPY src/main src/main
# Las pruebas usan PostgreSQL y corren antes de publicar (./mvnw verify); aquí solo se empaqueta.
RUN ./mvnw -q -B package -Dmaven.test.skip=true

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
USER app
WORKDIR /app
COPY --from=build /src/target/app.jar app.jar
ENV JAVA_TOOL_OPTIONS="-Xmx190m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -Xss512k -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
