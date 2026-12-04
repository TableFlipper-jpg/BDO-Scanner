# Runs the BDO Scanner on Render (a Web Service with the Docker runtime; a Static Site cannot run Java):
# the website (Server.java) and the scanner (bdo-test/Main.java) in one container.
# An upload is saved to BDO_UPLOADS, the scanner watches that folder and scans it, and the Summary page
# shows the totals of the latest scan.
FROM eclipse-temurin:21-jdk

WORKDIR /app
COPY . .

# compile the website and the scanner together
RUN javac -d out Server.java bdo-test/*.java

# Server.java: pages from BDO_WEBSITE, uploads to BDO_UPLOADS; Main.java: watches BDO_UPLOADS, icons from BDO_DATA.
# Render passes the port to listen on in PORT (Server.java reads it; 5000 if not set).
ENV BDO_WEBSITE=/app \
    BDO_UPLOADS=/app/BackEnd/Uploads \
    BDO_DATA=/app/icons_and_data
EXPOSE 5000

# Both programs in one container, sized for Render's free plan (512 MB): the scanner runs in the background,
# the website in front (when it stops, the container stops).
CMD ["sh", "-c", "mkdir -p \"$BDO_UPLOADS\" && java -XX:+UseSerialGC -Xmx200m -cp out Main & exec java -XX:+UseSerialGC -Xmx96m -cp out Server"]
