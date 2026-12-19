FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Cached until pom.xml changes, so a code change does not download the libraries again.
RUN ./mvnw -B -ntp dependency:go-offline
COPY src/main src/main
RUN ./mvnw -B -ntp package -Dmaven.test.skip=true \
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
