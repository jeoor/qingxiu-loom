FROM tomcat:10.1-jre17-temurin

ENV AVATAR_DIR=/var/lib/qingxiu/avatars
RUN rm -rf /usr/local/tomcat/webapps/* \
    && mkdir -p /usr/local/tomcat/conf/Catalina/localhost "$AVATAR_DIR" \
    && chown -R 10001:10001 /usr/local/tomcat/webapps "$AVATAR_DIR"
COPY app/qingxiu.war /usr/local/tomcat/webapps/ROOT.war
USER 10001:10001
EXPOSE 8080
