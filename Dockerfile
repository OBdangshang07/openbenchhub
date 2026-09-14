FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q package -DskipTests
FROM eclipse-temurin:21-jre
RUN groupadd --gid 10001 openbenchhub && useradd --uid 10001 --gid 10001 --no-create-home openbenchhub && mkdir /data && chown openbenchhub:openbenchhub /data
WORKDIR /app
COPY --from=build /build/target/openbenchhub-api-*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
