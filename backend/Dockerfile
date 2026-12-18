ARG MAVEN_IMAGE=maven:3.9-eclipse-temurin-21
ARG JRE_IMAGE=eclipse-temurin:21-jre
FROM ${MAVEN_IMAGE} AS build
ARG MAVEN_OFFLINE=
WORKDIR /build/tmsone
COPY pom.xml .
COPY src ./src
RUN mvn -B -ntp ${MAVEN_OFFLINE} verify && test -s target/tmsone-api-0.1.0-SNAPSHOT.jar

FROM ${JRE_IMAGE}
USER root
RUN apt-get update \
    && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-eng tesseract-ocr-ara fonts-dejavu-core fonts-dejavu-extra \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /build/tmsone/target/tmsone-api-0.1.0-SNAPSHOT.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=65.0","-jar","/app/app.jar"]
