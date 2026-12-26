# syntax=docker/dockerfile:1
# Optional trusted dependency cache; never contains a previously compiled application JAR.
# --build-context maven-repository-seed=/path/to/.m2/repository
FROM scratch AS maven-repository-seed
FROM maven:3.9.11-eclipse-temurin-21@sha256:6fdc855a6ed81d288ca7ca37ac6ff5e9308b612485c0801d70b25a858c83d237 AS build
ENV MAVEN_OPTS="-Xmx512m -XX:ActiveProcessorCount=1"
WORKDIR /build
COPY pom.xml .
COPY src src
COPY tools/obh-cli tools/obh-cli
ARG MAVEN_ARGS=
RUN --mount=type=cache,id=obh-maven21,target=/root/.m2/repository \
    --mount=type=bind,from=maven-repository-seed,source=/,target=/maven-seed \
    cp -a /maven-seed/. /root/.m2/repository/ && mvn -B -ntp ${MAVEN_ARGS} package -DskipTests
FROM eclipse-temurin:21-jre@sha256:49e21e16e3c86eb7816a44a67549910ed090fbeb40c29c525d58bf5e02e91b0f
RUN groupadd --gid 10001 openbenchhub && useradd --uid 10001 --gid 10001 --no-create-home openbenchhub && mkdir /data && chown openbenchhub:openbenchhub /data
WORKDIR /app
COPY --from=build /build/target/openbenchhub-api-*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
