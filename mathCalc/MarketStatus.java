import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * MarketStatus - how each item is doing on the Central Market right now, so the Summary page can warn the user:
 *
 *   SOLD_OUT     nobody is selling it (stock 0): yours would sell instantly
 *   AT_MAX       it trades at the highest price the game allows: in demand, sells fast
 *   MIN_LISTED   it trades at the lowest price the game allows, with copies sitting unsold: hard to sell
 *   NORMAL       anything else
 *
 * Uses the official market's GetWorldMarketSubList (one item per request): base price, stock, the game's hard
 * minimum / maximum price, and the last price it sold for. A few requests run at the same time, so a storage of
 * ~90 items takes a few seconds.
 *
 * "sellNow" is an estimate of what one would sell for right now. The exact highest buy order is in the market's
 * order book, which the official market sends compressed, so the last sold price is used instead
 * (the hard maximum when it is in demand, the hard minimum when it is stuck there).
 *
 * Try it on a scan (from the project folder, after: javac -d bin\math mathCalc\*.java):
 *   java -cp bin\math MarketStatus Screenshots\Uploads\results\<scan>-totals.csv
 */
public class MarketStatus {

    enum State { SOLD_OUT, AT_MAX, MIN_LISTED, NORMAL }

    /** One item's market situation. message is the text the page shows (empty for NORMAL). */
    record Status(String id, long basePrice, long stock, long priceMin, long priceMax, long lastSold,
                  long sellNow, State state, String message) {}

    /** How many market requests run at the same time (kept small: the market's firewall refuses bursts). */
    static final int AT_ONCE = 3;
    /** Pause after each request, per worker, in milliseconds. */
    static final long PAUSE_MS = 150;
    /** Tries per item when the market doesn't answer. */
    static final int TRIES = 3;

    /*
     * The market's firewall (Imperva / Incapsula) blocks a computer for a while after too many requests (we saw it
     * after ~150-200 in a couple of minutes). So:
     *  - every answer is remembered for REMEMBER_MS; storages share many items, so most scans need few requests
     *  - when the firewall's block page comes back, nothing is asked for BLOCK_PAUSE_MS (asking again would only
     *    keep the block going); remembered answers are used meanwhile, even if they are older
     */
    static final long REMEMBER_MS = 30 * 60_000L;
    static final long BLOCK_PAUSE_MS = 15 * 60_000L;

    record Remembered(Status status, long at) {}
    static final Map<String, Remembered> MEMORY = new java.util.concurrent.ConcurrentHashMap<>();
    static volatile long blockedUntil = 0;

    /** Thrown when the market's firewall sends its block page instead of an answer. */
    static class BlockedException extends IOException {
        BlockedException() { super("blocked by the market's firewall (too many requests); waiting before asking again"); }
    }


    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.out.println("Usage: java -cp bin\\math MarketStatus <scan>-totals.csv [region]");
            return;
        }
        String region = args.length > 1 ? args[1] : "NA";
        Map<String, StorageValue.Price> prices =
                MarketPrices.forScan(Path.of(args[0]), Path.of("icons_and_data/icons/manifest.csv"), region);
        List<String> ids = prices.values().stream().map(StorageValue.Price::id).toList();

        long start = System.currentTimeMillis();
        Map<String, Status> status = forIds(ids, region);
        System.out.printf("%d items in %.1f s%n%n", status.size(), (System.currentTimeMillis() - start) / 1000.0);

        Map<State, Integer> counts = new LinkedHashMap<>();
        prices.forEach((name, p) -> {
            Status s = status.get(p.id());
            if (s == null) return;
            counts.merge(s.state(), 1, Integer::sum);
            if (s.state() != State.NORMAL) {
                System.out.printf("%-28s %-10s sell now %,12d   %s%n", name, s.state(), s.sellNow(), s.message());
            }
        });
        System.out.println();
        counts.forEach((state, n) -> System.out.println(state + ": " + n));
    }


    /** The market situation of every item id (ids the market doesn't sell are left out). */
    static Map<String, Status> forIds(Collection<String> ids, String region)
            throws IOException, InterruptedException {
        String base = MarketPrices.MARKETS.get(region);
        if (base == null) throw new IllegalArgumentException("Unknown market region: " + region);

        Map<String, Status> result = new LinkedHashMap<>();
        List<String> toAsk = new ArrayList<>();
        long now = System.currentTimeMillis();
        boolean blocked = now < blockedUntil;
        for (String id : new LinkedHashSet<>(ids)) {
            Remembered r = MEMORY.get(region + ":" + id);
            if (r != null && (blocked || now - r.at() < REMEMBER_MS)) {
                if (r.status() != null) result.put(id, r.status());  // remembered (null = not sold there)
            } else if (!blocked) {
                toAsk.add(id);
            }
        }
        if (blocked) {
            System.out.println("MarketStatus: market blocked us recently, using remembered answers only");
            return result;
        }

        // Ask about the rest, several at the same time: each item is its own task, AT_ONCE of them run together
        ExecutorService pool = Executors.newFixedThreadPool(AT_ONCE);
        try {
            Map<String, Future<Status>> tasks = new LinkedHashMap<>();
            for (String id : toAsk) {
                tasks.put(id, pool.submit(() -> fetchOne(base, id)));
            }
            List<String> failed = new ArrayList<>();
            String reason = "";
            for (Map.Entry<String, Future<Status>> task : tasks.entrySet()) {
                try {
                    Status s = task.getValue().get();           // waits for that item's answer
                    MEMORY.put(region + ":" + task.getKey(), new Remembered(s, System.currentTimeMillis()));
                    if (s != null) result.put(task.getKey(), s);
                } catch (ExecutionException e) {
                    failed.add(task.getKey());                   // one item failing doesn't stop the others
                    reason = String.valueOf(e.getCause().getMessage());
                }
            }
            if (!failed.isEmpty()) {
                System.out.println("MarketStatus: no answer for " + failed.size() + " items (" + reason + ")");
            }
            return result;
        } finally {
            pool.shutdownNow();                                  // stops waiting tasks too (after a block)
        }
    }


    /** Asks the market about one item, trying again a few times if it doesn't answer. null = not sold there. */
    static Status fetchOne(String base, String id) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/GetWorldMarketSubList"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("User-Agent", "BlackDesert")
                .POST(HttpRequest.BodyPublishers.ofString("{\"keyType\":0,\"mainKey\":" + id + "}"))
                .build();
        IOException last = null;
        for (int attempt = 1; attempt <= TRIES; attempt++) {
            if (System.currentTimeMillis() < blockedUntil) throw new BlockedException();  // another worker saw it
            try {
                HttpResponse<String> response = MarketPrices.HTTP.send(request, HttpResponse.BodyHandlers.ofString());
                String body = response.body();
                if (body.contains("Incapsula") || body.contains("_Incapsula_Resource")) {
                    blockedUntil = System.currentTimeMillis() + BLOCK_PAUSE_MS;   // stop everyone asking
                    throw new BlockedException();
                }
                if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
                Status status = parse(id, MarketPrices.resultMsg(body));
                Thread.sleep(PAUSE_MS);                          // a short gap before this worker's next item
                return status;
            } catch (BlockedException e) {
                throw e;                                         // no retrying into a block
            } catch (IOException e) {
                last = e;
                Thread.sleep(2000L * attempt);                   // wait longer each time: 2 s, 4 s, 6 s
            }
        }
        throw last;
    }


    /**
     * The answer has one line per enhancement level ("|" between them); the first is the normal item:
     *   itemId-minEnhance-maxEnhance-basePrice-stock-totalTrades-priceMin-priceMax-lastSoldPrice-lastSoldTime
     *   4680  -0         -0         -10100    -23496-103749319  -1650   -20000  -10100       -1796839575
     */
    static Status parse(String id, String resultMsg) {
        String first = resultMsg.split("\\|")[0];
        String[] f = first.split("-");
        if (f.length < 10) return null;                          // the market doesn't sell this item
        long basePrice = Long.parseLong(f[3]);
        long stock = Long.parseLong(f[4]);
        long priceMin = Long.parseLong(f[6]);
        long priceMax = Long.parseLong(f[7]);
        long lastSold = Long.parseLong(f[8]);
        return classify(id, basePrice, stock, priceMin, priceMax, lastSold);
    }


    /** Decides the state, the message the user sees, and the sell-now estimate. */
    static Status classify(String id, long basePrice, long stock, long priceMin, long priceMax, long lastSold) {
        long recent = lastSold > 0 ? lastSold : basePrice;       // what it really traded for last
        if (stock == 0) {
            return new Status(id, basePrice, stock, priceMin, priceMax, lastSold, Math.max(recent, basePrice),
                    State.SOLD_OUT, "Bought out: nobody is selling, yours would sell instantly");
        }
        if (basePrice >= priceMax || recent >= priceMax) {
            return new Status(id, basePrice, stock, priceMin, priceMax, lastSold, priceMax,
                    State.AT_MAX, "In demand: selling at the maximum price");
        }
        if (basePrice <= priceMin || recent <= priceMin) {
            return new Status(id, basePrice, stock, priceMin, priceMax, lastSold, priceMin,
                    State.MIN_LISTED, String.format("Stuck at the minimum price: %,d listed, hard to sell", stock));
        }
        return new Status(id, basePrice, stock, priceMin, priceMax, lastSold, recent, State.NORMAL, "");
    }
}
