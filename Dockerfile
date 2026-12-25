# The jar is built outside, by ./gradlew bootJar. Nothing runs while the image is built, so the same file works
# for ARM and Intel without emulation.
FROM eclipse-temurin:27-jre

ARG JAR=build/libs/tomato-0.0.1-SNAPSHOT.jar
WORKDIR /app
COPY --chmod=444 ${JAR} tomato.jar

# Not root. The number needs no entry in /etc/passwd.
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "tomato.jar"]
