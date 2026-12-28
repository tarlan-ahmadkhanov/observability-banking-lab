# Сборка. Тесты здесь не запускаются: им нужен Docker (./mvnw test на хосте)
FROM maven:3.9.15-eclipse-temurin-21 AS build
WORKDIR /build
# Зависимости отдельным слоем: не скачиваются заново при изменении кода
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q package -DskipTests \
    && java -Djarmode=tools -jar target/*.jar extract --layers --destination /extracted \
    && mv /extracted/application/*.jar /extracted/application/app.jar

FROM eclipse-temurin:21.0.13.1_2-jre
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
# Агент OpenTelemetry; подключается и включается в docker-compose.yml
COPY --from=build /build/target/agent/opentelemetry-javaagent.jar ./
# Непривилегированный пользователь
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
