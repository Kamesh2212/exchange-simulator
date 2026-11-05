FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY target/exchange-engine-0.0.1-SNAPSHOT.jar app.jar
EXPOSE 8083
EXPOSE 9876
ENTRYPOINT ["java", "-jar", "app.jar"]