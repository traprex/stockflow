FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml ./
COPY *.java *.sql application.properties index.html style.css demo.js ./
RUN mvn -B -DskipTests package
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/stockflow-1.0.0.jar /app/stockflow.jar
ENV STOCKFLOW_BIND=0.0.0.0
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","/app/stockflow.jar"]
