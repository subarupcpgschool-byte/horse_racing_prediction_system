FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
COPY gradlew gradlew.bat build.gradle settings.gradle ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --no-daemon --version
COPY src src
RUN ./gradlew --no-daemon clean bootWar

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /app/build/libs/horse-racing.war app.war
USER 10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.war"]
