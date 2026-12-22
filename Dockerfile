FROM eclipse-temurin:21-jdk AS build
# PostgreSQL de las pruebas no arranca como root.
RUN useradd --create-home constructor && mkdir /src && chown constructor /src
USER constructor
WORKDIR /src
COPY --chown=constructor .mvn .mvn
COPY --chown=constructor mvnw pom.xml ./
RUN ./mvnw -q -B dependency:go-offline
COPY --chown=constructor src src
# Compila y corre todas las pruebas: si una falla, la imagen no se construye y sigue publicada la versión anterior.
RUN ./mvnw -q -B verify

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
USER app
WORKDIR /app
COPY --from=build /src/target/app.jar app.jar
ENV JAVA_TOOL_OPTIONS="-Xmx190m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -Xss512k -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
