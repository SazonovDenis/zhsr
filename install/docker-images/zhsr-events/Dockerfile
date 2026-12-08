# Рассыльщик уведомлений zhsr-events (Spring Boot, без веб-сервера) на JRE 22: библиотеки lib/kis-* собраны под
# Java 22. Параметры - .env, смонтированный в /app; память JVM - JAVA_OPTS в docker-compose.yml
FROM eclipse-temurin:22-jre-noble

WORKDIR /app
COPY ./tmp/zhsr-events-0.0.1.jar /app/

CMD ["sh", "-c", "exec java $JAVA_OPTS -jar zhsr-events-0.0.1.jar"]
