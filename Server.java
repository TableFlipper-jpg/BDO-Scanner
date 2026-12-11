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

    // Storage values (mathCalc): item ids for live market prices, a saved price file to fall back on when the market
    // is blocking us (made by: python bdo_market.py in IconGrabber\Icons_Data), and the market region.
    static final Path MANIFEST = Paths.get("icons_and_data/icons/manifest.csv").toAbsolutePath();
    static final Path MARKET_FILE = Paths.get("IconGrabber/Icons_Data/bdo_output/market_NA.csv").toAbsolutePath();
    static final String REGION = System.getenv().getOrDefault("BDO_REGION", "NA");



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
        // the list of every uploaded file and the latest scan of anyone: only on this computer, not through the tunnel
        // (there each visitor gets the results of their own upload back from /api/upload)
        if (!API_ONLY) s.createContext("/api/files", api(Server::files));



        // DB PERSON: replace "[]" in the next two lines with the result of your SELECT, returned as JSON.
        //   /api/summary -> feeds summary.html. Needs: a JSON array of objects, e.g. [{"item":"Total","value":"120"}]
        //   /api/graph   -> feeds graph.html.   Same format.
        //   The key names in the JSON become the table headers on the page.


        // Until there is a database: the item totals of the most recent scan, as the scanner saved them in
        // <uploads>/results/<name>-totals.csv
        if (!API_ONLY) s.createContext("/api/summary", api(Server::latestTotals));
        // the newest scan with its market value (feeds summary.js on this computer)
        if (!API_ONLY) s.createContext("/api/value", api(Server::latestValue));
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
        // too many uploads from this visitor (or from everyone) in the last minute: refuse before reading the file
        String tooMany = tooManyUploads(visitor(x));
        if (tooMany != null) { refuse(x, 429, tooMany); return; }
        String length = x.getRequestHeaders().getFirst("Content-Length");
        if (length != null && length.matches("\\d{1,18}") && Long.parseLong(length) > MAX_UPLOAD) {
            refuse(x, 413, "That file is too big (25 MB at most).");
            return;
        }
        String boundary = "--" + type.substring(type.indexOf("boundary=") + 9).replace("\"", "");
        byte[] raw = x.getRequestBody().readNBytes((int) MAX_UPLOAD + 1);
        if (raw.length > MAX_UPLOAD) { refuse(x, 413, "That file is too big (25 MB at most)."); return; }
        String body = new String(raw, StandardCharsets.ISO_8859_1);
        int f = body.indexOf("filename=\"");
        int q = f < 0 ? -1 : body.indexOf('"', f + 10);
        if (q < 0) { json(x, 400, "{\"status\":\"error\"}"); return; }
        String name = body.substring(f + 10, q);
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1)
                   .replaceAll("[^A-Za-z0-9._-]", "_");
        int start = body.indexOf("\r\n\r\n", f) + 4;
        int end = body.indexOf("\r\n" + boundary, start);
        String lower = name.toLowerCase();
        boolean png = lower.endsWith(".png");
        // through the tunnel only screenshots are taken: they are all the scanner reads
        if (name.isEmpty() || end < start || !(png || !API_ONLY && (lower.endsWith(".pdf")
                || lower.endsWith(".jpg") || lower.endsWith(".jpeg")))) {
            refuse(x, 400, API_ONLY ? "Please upload a .png screenshot." : "Please upload a PNG, JPG, or PDF file.");
            return;
        }
        byte[] data = body.substring(start, end).getBytes(StandardCharsets.ISO_8859_1);
        if (png) {
            String problem = pngProblem(data);
            if (problem != null) { refuse(x, 400, problem); return; }
        }
        if (folderSize(UPLOADS) + data.length > MAX_FOLDER) {
            System.out.println("Refused an upload: " + UPLOADS + " is full (" + (MAX_FOLDER >> 20) + " MB). Move or delete old uploads.");
            refuse(x, 507, "The scanner's storage is full right now. Please try again later.");
            return;
        }
        // a new name every time, so an upload never replaces another file: <name>-<date-time>-<random>.<ext>
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : "upload";
        name = stem.substring(0, Math.min(stem.length(), 40)) + "-"
                + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault()).format(java.time.Instant.now())
                + "-" + Integer.toHexString(0x10000 + RANDOM.nextInt(0xf0000)) + lower.substring(dot);
        long savedAt = System.currentTimeMillis();
        Files.write(UPLOADS.resolve(name), data);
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
                    json(x, 200, "{\"status\":\"ok\",\"file\":\"" + jsonText(name) + "\",\"rows\":" + totalsJson(totals)
                            + ",\"value\":" + priceScan(totals) + "}");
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
    /** Biggest picture accepted: 40 million pixels (an 8K capture is 33 million). */
    static final long MAX_PIXELS = 40_000_000L;
    /** The upload folder (with the scanner's results) may hold this much; after that uploads are refused. */
    static final long MAX_FOLDER = 2048L << 20;
    /** Uploads per minute: from one visitor, and from everyone together. */
    static final int PER_VISITOR = 6, PER_MINUTE = 30;
    static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    /** Sends {"status":"error","message":...}; main.js shows the message to the visitor. */
    static void refuse(HttpExchange x, int code, String message) throws IOException {
        json(x, code, "{\"status\":\"error\",\"message\":\"" + jsonText(message) + "\"}");
    }

    /**
     * Who is uploading. Through ngrok every request comes from ngrok itself, and ngrok adds the visitor's own
     * address as the LAST entry of X-Forwarded-For (anything before it the visitor could have written themselves).
     */
    static String visitor(HttpExchange x) {
        String forwarded = x.getRequestHeaders().getFirst("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.substring(forwarded.lastIndexOf(',') + 1).trim();
        }
        return x.getRemoteAddress().getAddress().getHostAddress();
    }

    static final java.util.Map<String, java.util.ArrayDeque<Long>> RECENT = new java.util.HashMap<>();

    /** Counts this upload; returns the reason to refuse it if the visitor or everyone together is over the limit. */
    static synchronized String tooManyUploads(String who) {
        long now = System.currentTimeMillis();
        RECENT.values().forEach(times -> { while (!times.isEmpty() && times.peekFirst() < now - 60_000) times.pollFirst(); });
        RECENT.values().removeIf(java.util.ArrayDeque::isEmpty);
        int everyone = RECENT.values().stream().mapToInt(java.util.ArrayDeque::size).sum();
        java.util.ArrayDeque<Long> mine = RECENT.computeIfAbsent(who, k -> new java.util.ArrayDeque<>());
        if (mine.size() >= PER_VISITOR) return "Too many uploads. Please wait a minute and try again.";
        if (everyone >= PER_MINUTE) return "The scanner is busy. Please try again in a minute.";
        mine.addLast(now);
        return null;
    }

    /**
     * Why these bytes are not a usable PNG, or null if they are. Reads the size from the PNG header without
     * opening the picture, so a small file made to unpack into an enormous picture is refused before the
     * scanner tries to open it.
     */
    static String pngProblem(byte[] d) {
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
        if (d.length < 24 || !java.util.Arrays.equals(java.util.Arrays.copyOf(d, 8), signature)
                || d[12] != 'I' || d[13] != 'H' || d[14] != 'D' || d[15] != 'R') {
            return "That file is not a PNG picture.";
        }
        long width = java.nio.ByteBuffer.wrap(d, 16, 4).getInt() & 0xffffffffL;
        long height = java.nio.ByteBuffer.wrap(d, 20, 4).getInt() & 0xffffffffL;
        if (width == 0 || height == 0 || width * height > MAX_PIXELS) {
            return "That picture is too big (" + width + " x " + height + " pixels) to be a screenshot.";
        }
        return null;
    }

    /** Total size of the files in a folder and its subfolders (the scanner's results). */
    static long folderSize(Path folder) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(Files::isRegularFile).mapToLong(p -> {
                try { return Files.size(p); } catch (IOException e) { return 0; }
            }).sum();
        }
    }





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




    /**
     * Prices one scan: live prices (falling back to the saved price file when the market is blocking us), writes the
     * value CSV (mathCalc/StorageValue), adds each item's market situation (mathCalc/MarketStatus), and returns it
     * as JSON for the Summary page:
     *   {"screenshot": "...png", "pricedAt": 1765..., "rows": [{Item, Quantity, PriceEach, Value,
     *                                                         SellNow, State, Message}, ...]}
     * A problem here never breaks an upload: the page just gets no rows.
     */
    static String priceScan(Path totals) {
        String screenshot = totals.getFileName().toString().replace("-totals.csv", ".png");
        try {
            java.util.Map<String, StorageValue.Price> prices;
            try {
                prices = MarketPrices.forScan(totals, MANIFEST, REGION);
            } catch (IOException e) {
                System.out.println("Live prices failed, using the saved price file " + MARKET_FILE);
                prices = StorageValue.loadPrices(MARKET_FILE);
            }
            java.util.List<StorageValue.Line> lines = StorageValue.valueStorage(totals, prices);
            StorageValue.writeCsv(lines, StorageValue.defaultOutput(totals));
            String crafted = craftedJson(totals, lines);

            java.util.List<String> ids = lines.stream().map(StorageValue.Line::id).filter(id -> !id.isEmpty()).toList();
            java.util.Map<String, MarketStatus.Status> status = MarketStatus.forIds(ids, REGION);

            return "{\"screenshot\":\"" + jsonText(screenshot) + "\",\"pricedAt\":" + System.currentTimeMillis()
                    + ",\"crafted\":" + crafted + ",\"rows\":" + valueJson(lines, status) + "}";
        } catch (IOException | InterruptedException | RuntimeException e) {
            System.out.println("Could not price " + screenshot + ": " + e);
            return "{\"screenshot\":\"" + jsonText(screenshot) + "\",\"rows\":[]}";
        }
    }

    /** The crafting plan, leftovers and other crafts as JSON. null if that part fails, so the rest still shows. */
    static String craftedJson(Path totals, java.util.List<StorageValue.Line> storage) {
        try {
            CraftedValue.Result r = CraftedValue.forScan(totals, storage, REGION, MARKET_FILE);
            Path csv = StorageValue.defaultOutput(totals);
            CraftedValue.writeCsv(r, csv.resolveSibling(
                    csv.getFileName().toString().replace("-storage-value.csv", "-crafted-value.csv")));
            String leftovers = r.leftovers().stream().map(l -> "{\"Item\":\"" + jsonText(l.name()) + "\",\"Quantity\":"
                    + l.quantity() + ",\"Value\":" + l.value() + "}").collect(Collectors.joining(",", "[", "]"));
            return "{\"plan\":" + craftsJson(r.plan()) + ",\"leftovers\":" + leftovers
                    + ",\"all\":" + craftsJson(r.all()) + ",\"missing\":" + craftsJson(r.missing()) + "}";
        } catch (IOException | InterruptedException | RuntimeException e) {
            System.out.println("Could not work out crafting for " + totals.getFileName() + ": " + e);
            return "null";
        }
    }

    static String craftsJson(java.util.List<CraftedValue.Craft> crafts) {
        return crafts.stream().map(c -> "{\"Item\":\"" + jsonText(c.made().name()) + "\",\"CanMake\":" + c.made().quantity()
                + ",\"Value\":" + c.value() + ",\"IngredientsValue\":" + c.ingredientsValue() + ",\"Profit\":" + c.profit()
                + ",\"Uses\":" + itemsJson(c.used()) + ",\"Bonus\":" + itemsJson(c.bonus())
                + ",\"Need\":" + (c.need() == null ? "null" : itemsJson(java.util.List.of(c.need())))
                + ",\"NoPrice\":\"" + jsonText(String.join(", ", c.noPrice())) + "\"}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    static String itemsJson(java.util.List<CraftedValue.Item> items) {
        return items.stream().map(i -> "{\"Item\":\"" + jsonText(i.name()) + "\",\"Quantity\":" + i.quantity() + "}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** StorageValue's lines plus MarketStatus's answers, as a JSON array for the page. */
    static String valueJson(java.util.List<StorageValue.Line> lines, java.util.Map<String, MarketStatus.Status> status) {
        StringBuilder out = new StringBuilder("[");
        for (StorageValue.Line l : lines) {
            MarketStatus.Status s = status.get(l.id());
            if (out.length() > 1) out.append(',');
            out.append("{\"Item\":\"").append(jsonText(l.name())).append('"')
               .append(",\"Quantity\":").append(l.quantity())
               .append(",\"PriceEach\":").append(l.priceEach() == null ? "null" : l.priceEach())
               .append(",\"Value\":").append(l.priceEach() == null ? "null" : l.totalValue())
               .append(",\"SellNow\":").append(s == null ? "null" : s.sellNow())
               .append(",\"State\":\"").append(s == null ? "" : s.state()).append('"')
               .append(",\"Message\":\"").append(s == null ? "" : jsonText(s.message())).append("\"}");
        }
        return out.append(']').toString();
    }

    // GET /api/value: the newest scan, priced (only on this computer; website visitors get theirs with the upload)
    static void latestValue(HttpExchange x) throws IOException {
        Path newest = newestTotals();
        json(x, 200, newest == null ? "{\"screenshot\":\"\",\"rows\":[]}" : priceScan(newest));
    }

    /** The most recent results/<name>-totals.csv in the upload folder, or null if nothing was scanned yet. */
    static Path newestTotals() throws IOException {
        Path results = UPLOADS.resolve("results");
        if (!Files.isDirectory(results)) return null;
        try (Stream<Path> list = Files.list(results)) {
            return list.filter(p -> p.getFileName().toString().endsWith("-totals.csv"))
                    .max(java.util.Comparator.comparingLong(p -> p.toFile().lastModified())).orElse(null);
        }
    }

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