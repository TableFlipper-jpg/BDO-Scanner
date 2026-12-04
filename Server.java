// Run:  java Server.java     Then open http://localhost:5000
// DB PERSON and BACKEND PERSON: look for your name in the comments below. They only say what to add and where.
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.stream.Collectors;
import java.util.stream.Stream;
// DB PERSON: add  import java.sql.*;  here when you add the database code.



public class Server {
    // Run from the project folder, the defaults connect the website to the scanner: uploads are saved to
    // Screenshots, the folder the scanner (bdo-test/Main.java) watches, and it scans each one as it arrives.
    // BDO_UPLOADS / BDO_WEBSITE override them (the Dockerfile sets both for Render).
    static Path UPLOADS = Paths.get(System.getenv().getOrDefault("BDO_UPLOADS", "Screenshots")).toAbsolutePath().normalize();
    static Path WEBSITE = Paths.get(System.getenv().getOrDefault("BDO_WEBSITE", ".")).toAbsolutePath().normalize();



    // DB PERSON: add the database connection string here (for example a SQLite file or your DBeaver database).
    //            Add the SQL text for your queries here too, so they are easy to find and change.



    public static void main(String[] args) throws Exception {
        Files.createDirectories(UPLOADS);


        // DB PERSON: create the table(s) here (CREATE TABLE IF NOT EXISTS ...).
        //            Choose the column names and tell the BACKEND PERSON what they are.


        // Render (and other hosts) say which port to use in the PORT environment variable; 5000 on your own computer
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "5000"));
        HttpServer s = HttpServer.create(new InetSocketAddress(port), 0);
        s.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8)); // an upload waiting for its scan does not hold up the others
        s.createContext("/", API_ONLY ? Server::backendOnly : Server::site);
        s.createContext("/api/upload", api(Server::upload));
        s.createContext("/api/files", api(Server::files));



        // DB PERSON: replace "[]" in the next two lines with the result of your SELECT, returned as JSON.
        //   /api/summary -> feeds summary.html. Needs: a JSON array of objects, e.g. [{"item":"Total","value":"120"}]
        //   /api/graph   -> feeds graph.html.   Same format.
        //   The key names in the JSON become the table headers on the page.


        // Until there is a database: the item totals of the most recent scan, as the scanner saved them in
        // <uploads>/results/<name>-totals.csv
        s.createContext("/api/summary", api(Server::latestTotals));
        s.createContext("/api/graph", api(x -> json(x, 200, "[]")));
        s.start();
        System.out.println(API_ONLY
                ? "Backend running on port " + port + " (only /api; the pages come from the website on Render)"
                : "Open http://localhost:" + port + "   (uploads go to " + UPLOADS + ")");
    }

    // BDO_API_ONLY=1: the website lives elsewhere (Render) and reaches this computer through a tunnel, so only
    // answer /api here. Otherwise anyone with the tunnel address could read every file in the project folder.
    static final boolean API_ONLY = "1".equals(System.getenv("BDO_API_ONLY"));

    static void backendOnly(HttpExchange x) throws IOException {
        json(x, x.getRequestURI().getPath().equals("/") ? 200 : 404,
                "{\"status\":\"" + (x.getRequestURI().getPath().equals("/") ? "BDO Scanner backend is running" : "not found") + "\"}");
    }

    /** Lets pages from another site (the website on Render) call this /api address: answers the browser's check first. */
    static com.sun.net.httpserver.HttpHandler api(com.sun.net.httpserver.HttpHandler h) {
        return x -> {
            if (x.getRequestMethod().equals("OPTIONS")) {
                x.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                x.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
                x.getResponseHeaders().set("Access-Control-Allow-Headers", "*");
                x.sendResponseHeaders(204, -1);
                x.close();
            } else h.handle(x);
        };
    }




    // POST /api/upload
    static void upload(HttpExchange x) throws IOException {
        String type = x.getRequestHeaders().getFirst("Content-Type");
        if (!x.getRequestMethod().equals("POST") || type == null || !type.contains("boundary=")) {
            json(x, 400, "{\"status\":\"error\"}");
            return;
        }
        String boundary = "--" + type.substring(type.indexOf("boundary=") + 9).replace("\"", "");
        byte[] raw = x.getRequestBody().readNBytes((int) MAX_UPLOAD + 1);
        if (raw.length > MAX_UPLOAD) { json(x, 413, "{\"status\":\"error\",\"message\":\"File too big.\"}"); return; }
        String body = new String(raw, StandardCharsets.ISO_8859_1);
        int f = body.indexOf("filename=\"");
        if (f < 0) { json(x, 400, "{\"status\":\"error\"}"); return; }
        String name = body.substring(f + 10, body.indexOf('"', f + 10));
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1)
                   .replaceAll("[^A-Za-z0-9._-]", "_");
        int start = body.indexOf("\r\n\r\n", f) + 4;
        int end = body.indexOf("\r\n" + boundary, start);
        String lower = name.toLowerCase();
        if (name.isEmpty() || end < start || !(lower.endsWith(".pdf") || lower.endsWith(".png")
                || lower.endsWith(".jpg") || lower.endsWith(".jpeg"))) {
            json(x, 400, "{\"status\":\"error\"}");
            return;
        }
        long savedAt = System.currentTimeMillis();
        Files.write(UPLOADS.resolve(name), body.substring(start, end).getBytes(StandardCharsets.ISO_8859_1));
        System.out.println("Saved: " + UPLOADS.resolve(name));



        // BACKEND PERSON: call your method here, right after the file is saved, for example
        //                 process(UPLOADS.resolve(name));   (wrap it in try/catch so a failure does not break the upload)



        // The scanner (bdo-test/Main.java, started next to this server) sees the new .png and writes
        // results/<name>-totals.csv. Wait for it, so the website gets the final data in this same answer:
        //   {"status":"ok","file":...,"rows":[{"Screenshot","Item","Total","Note"},...]}
        // "saved" = kept but not scanned (not a .png, or the scanner did not answer in time; is it running?)
        if (!lower.endsWith(".png")) {
            json(x, 200, "{\"status\":\"saved\",\"file\":\"" + jsonText(name) + "\",\"message\":\"Only .png screenshots are scanned.\"}");
            return;
        }
        Path totals = UPLOADS.resolve("results").resolve(name.substring(0, name.length() - 4) + "-totals.csv");
        for (long wait = 0; wait < SCAN_WAIT_MS; wait += 250) {
            try {
                if (Files.exists(totals) && Files.getLastModifiedTime(totals).toMillis() >= savedAt - 1000) {
                    Thread.sleep(250); // let the scanner finish writing the file
                    json(x, 200, "{\"status\":\"ok\",\"file\":\"" + jsonText(name) + "\",\"rows\":" + totalsJson(totals) + "}");
                    return;
                }
                Thread.sleep(250);
            } catch (InterruptedException e) { break; }
        }
        json(x, 200, "{\"status\":\"saved\",\"file\":\"" + jsonText(name)
                + "\",\"message\":\"Saved, but the scanner did not answer in time. Is it running?\"}");
    }

    /** How long an upload waits for the scanner's results before answering without them. */
    static final long SCAN_WAIT_MS = 90_000;
    /** Biggest upload accepted (a 4K screenshot is about 10 MB). */
    static final long MAX_UPLOAD = 25L << 20;





    // BACKEND PERSON: add  static void process(Path file) throws Exception  here.
    //   Job: open the uploaded file from the Uploads folder and read it.
    //        PDF     -> extract the text (for example with a PDF library such as PDFBox).
    //        PNG/JPG -> read the text with OCR (for example with Tess4J).
    //   Then pull out the values we need and give each one to the DB PERSON's save method.



    
    // DB PERSON: add  static void save(String file, String item, String value)  here.
    //   Job: insert ONE row into the table. The BACKEND PERSON calls it from process().
    //   Agree with the BACKEND PERSON on what file, item and value mean.

    // DB PERSON: add  static String query(String sql)  here.
    //   Job: run a SELECT and return the rows as a JSON array of objects (see /api/summary above).
    //   Escape quotes and line breaks in the values so the JSON stays valid.




    // GET /api/summary: the newest results/<name>-totals.csv written by the scanner, as
    //   [{"Screenshot": ..., "Item": ..., "Total": ..., "Note": ...}, ...]   ([] while nothing has been scanned)
    static void latestTotals(HttpExchange x) throws IOException {
        Path results = UPLOADS.resolve("results");
        Path newest = null;
        if (Files.isDirectory(results)) {
            try (Stream<Path> list = Files.list(results)) {
                newest = list.filter(p -> p.getFileName().toString().endsWith("-totals.csv"))
                        .max((a, b) -> {
                            try { return Files.getLastModifiedTime(a).compareTo(Files.getLastModifiedTime(b)); }
                            catch (IOException e) { return 0; }
                        }).orElse(null);
            }
        }
        json(x, 200, newest == null ? "[]" : totalsJson(newest));
    }

    /** results/<name>-totals.csv as a JSON array of {"Screenshot","Item","Total","Note"}. */
    static String totalsJson(Path csv) throws IOException {
        String shot = csv.getFileName().toString().replace("-totals.csv", ".png");
        StringBuilder out = new StringBuilder("[");
        java.util.List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        for (int i = 1; i < lines.size(); i++) { // line 0 is the header: item,total,rounded,unsure
            java.util.List<String> f = csvFields(lines.get(i));
            if (f.size() < 4) continue;
            String note = (f.get(2).equals("true") ? "rounded by the game" : "")
                    + (f.get(3).equals("true") ? (f.get(2).equals("true") ? "; " : "") + "check it" : "")
                    + (f.get(0).startsWith("NOT RECOGNISED") ? "not recognised" : "");
            if (out.length() > 1) out.append(',');
            out.append("{\"Screenshot\":\"").append(jsonText(shot)).append("\",\"Item\":\"").append(jsonText(f.get(0)))
               .append("\",\"Total\":\"").append(jsonText(f.get(1))).append("\",\"Note\":\"").append(jsonText(note)).append("\"}");
        }
        return out.append(']').toString();
    }

    /** One CSV line split into fields ("a,\"b, c\",d" -> a | b, c | d). */
    static java.util.List<String> csvFields(String line) {
        java.util.List<String> fields = new java.util.ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { cell.append('"'); i++; }
                else if (c == '"') quoted = false;
                else cell.append(c);
            } else if (c == '"') quoted = true;
            else if (c == ',') { fields.add(cell.toString()); cell.setLength(0); }
            else cell.append(c);
        }
        fields.add(cell.toString());
        return fields;
    }

    static String jsonText(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ");
    }




    // GET /api/files
    static void files(HttpExchange x) throws IOException {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
        try (Stream<Path> list = Files.list(UPLOADS)) {
            String rows = list.filter(Files::isRegularFile).sorted().map(p -> {
                try {
                    return "{\"file\":\"" + p.getFileName().toString().replace("\\", "\\\\").replace("\"", "\\\"")
                            + "\",\"uploaded\":\"" + fmt.format(Files.getLastModifiedTime(p).toInstant()) + "\"}";
                } catch (IOException e) { return "{}"; }
            }).collect(Collectors.joining(","));
            json(x, 200, "[" + rows + "]");
        }
    }



    // Shows index.html, graph.html, summary.html, css, js, images, video (BackEnd folder stays private)
    static void site(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        // home page: index.html if there is one, otherwise Index_BDO.html (web servers on Linux, like Render, care about upper/lower case)
        if (path.equals("/")) path = Files.isRegularFile(WEBSITE.resolve("index.html")) ? "/index.html" : "/Index_BDO.html";
        Path file = WEBSITE.resolve(path.substring(1)).normalize();
        boolean ok = file.startsWith(WEBSITE) && Files.isRegularFile(file)
                && !WEBSITE.relativize(file).getName(0).toString().equalsIgnoreCase("BackEnd");
        if (!ok) {
            byte[] msg = "Not found".getBytes();
            x.sendResponseHeaders(404, msg.length);
            x.getResponseBody().write(msg);
            x.close();
            return;
        }
        String n = file.getFileName().toString().toLowerCase();
        String t = n.endsWith(".html") ? "text/html; charset=utf-8" : n.endsWith(".css") ? "text/css"
                : n.endsWith(".js") ? "application/javascript" : n.endsWith(".webp") ? "image/webp"
                : n.endsWith(".png") ? "image/png" : n.endsWith(".jpg") || n.endsWith(".jpeg") ? "image/jpeg"
                : n.endsWith(".mp4") ? "video/mp4" : n.endsWith(".webm") ? "video/webm"
                : "application/octet-stream";
        byte[] data = Files.readAllBytes(file);
        x.getResponseHeaders().set("Content-Type", t);
        x.sendResponseHeaders(200, data.length);
        x.getResponseBody().write(data);
        x.close();
    }




    
    static void json(HttpExchange x, int code, String text) throws IOException {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", "application/json");
        x.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        x.sendResponseHeaders(code, data.length);
        x.getResponseBody().write(data);
        x.close();
    }
}