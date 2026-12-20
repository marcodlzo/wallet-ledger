# Has Maven inside. The wrapper would download it on each build, which Maven Central sometimes refuses.
FROM maven:3.10-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
# Cached until pom.xml changes, so a code change does not download the libraries again.
RUN mvn -B -ntp dependency:go-offline
COPY src/main src/main
RUN mvn -B -ntp package -Dmaven.test.skip=true \
 && java -Djarmode=tools -jar target/*.jar extract --layers --destination extracted --application-filename application.jar

FROM eclipse-temurin:21-jre
WORKDIR /application
COPY --from=build /build/extracted/dependencies/ ./
COPY --from=build /build/extracted/spring-boot-loader/ ./
COPY --from=build /build/extracted/snapshot-dependencies/ ./
COPY --from=build /build/extracted/application/ ./
# The application needs no write access and no privileges.
USER nobody
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "application.jar"]
