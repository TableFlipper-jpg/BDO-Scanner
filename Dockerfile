# Runs the BDO Scanner website (Server.java) on Render or any Docker host.
# Render: New > Web Service > this repository; it finds this Dockerfile and builds it.
FROM eclipse-temurin:21-jdk

WORKDIR /app
COPY . .

# Server.java serves the pages from BDO_WEBSITE and saves uploads to BDO_UPLOADS.
# Render passes the port to listen on in PORT (Server.java reads it; 5000 if not set).
ENV BDO_WEBSITE=/app \
    BDO_UPLOADS=/app/BackEnd/Uploads
EXPOSE 5000

# Java runs a single-file program straight from source, so no build step is needed.
CMD ["java", "Server.java"]
