# Build: the Maven wrapper pins the same Maven version used locally.
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN sh mvnw -B -q dependency:go-offline
COPY src src
RUN sh mvnw -B -q package -Dmaven.test.skip=true && cp target/order-processor-*.jar /app.jar

# Runtime: JRE only, unprivileged user. The JVM sizes its heap from the container memory limit.
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S app && adduser -S app -G app
COPY --from=build /app.jar /app/order-processor.jar
USER app
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["java", "-jar", "/app/order-processor.jar"]
