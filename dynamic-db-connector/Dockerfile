# build stage
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
# copy pom + sources
COPY pom.xml .
COPY src ./src
# mvn package (skip tests)
RUN mvn -B -DskipTests clean package

# runtime stage
FROM eclipse-temurin:21-jdk-jammy
WORKDIR /app
COPY --from=build /workspace/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
