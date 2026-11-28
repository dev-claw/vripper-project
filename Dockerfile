FROM azul/zulu-openjdk:25-latest
WORKDIR /opt/vripper-web
ENV JAVA_OPTS="-Xmx1g"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar vripper-web.jar"]
ADD vripper-web.jar /opt/vripper-web/vripper-web.jar
