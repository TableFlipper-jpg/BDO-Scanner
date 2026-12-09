import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MarketPrices - live Central Market prices for the items in one scan, from Pearl Abyss's official market
 * (documented at https://developers.veliainn.com/).
 *
 *   names in the scan --manifest.csv--> item ids --GetWorldMarketSearchList--> price of one
 */
public class MarketPrices {

    /** Each region's market address (more regions are listed on developers.veliainn.com). */
    static final Map<String, String> MARKETS = Map.of(
            "NA", "https://na-trade.naeu.playblackdesert.com/Trademarket",
            "EU", "https://eu-trade.naeu.playblackdesert.com/Trademarket");

    /** The market answers at most 100 ids per request. */
    static final int PER_REQUEST = 100;

    /** One HttpClient for the whole program (it reuses connections, so it's faster than making new ones). */
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();


    /**
     * Live prices for the items in one scan: item name (lowercase) -> Price (id and price of one),
     * the same kind of map StorageValue.loadPrices made from a file.
     */
    static Map<String, StorageValue.Price> forScan(Path totalsCsv, Path manifestCsv, String region)
            throws IOException, InterruptedException {
        Map<String, Set<String>> idsByName = loadIds(manifestCsv);

        // 1. Every name in this scan, and every id it could be (49 names in the manifest have several ids)
        Map<String, Set<String>> wanted = new LinkedHashMap<>();
        List<String> rows = Files.readAllLines(totalsCsv, StandardCharsets.UTF_8);
        for (String row : rows.subList(1, rows.size())) {               // item,total,rounded,unsure
            String name = StorageValue.csvFields(row).get(0).toLowerCase();
            Set<String> ids = idsByName.get(name);
            if (ids != null) wanted.put(name, ids);
        }

        // 2. Ask the market about all of those ids at once (about 1 request for a whole storage)
        Set<String> allIds = new LinkedHashSet<>();
        wanted.values().forEach(allIds::addAll);
        Map<String, Long> priceById = fetch(new ArrayList<>(allIds), region);

        // 3. Back to names: use the first id of each name that the market actually sells
        Map<String, StorageValue.Price> prices = new HashMap<>();
        wanted.forEach((name, ids) -> {
            for (String id : ids) {
                Long price = priceById.get(id);
                if (price != null) {
                    prices.put(name, new StorageValue.Price(id, price));
                    break;
                }
            }
        });
        return prices;
    }


    /** manifest.csv (file,name,grade,mainCategory,subCategory,id) -> name (lowercase) -> its ids. */
    static Map<String, Set<String>> loadIds(Path manifestCsv) throws IOException {
        List<String> rows = Files.readAllLines(manifestCsv, StandardCharsets.UTF_8);
        List<String> header = StorageValue.csvFields(rows.get(0).replace("\uFEFF", ""));
        int nameCol = header.indexOf("name"), idCol = header.indexOf("id");
        Map<String, Set<String>> ids = new HashMap<>();
        for (String row : rows.subList(1, rows.size())) {
            List<String> f = StorageValue.csvFields(row);
            if (f.size() <= Math.max(nameCol, idCol) || f.get(idCol).isEmpty()) continue;
            ids.computeIfAbsent(f.get(nameCol).toLowerCase(), k -> new LinkedHashSet<>()).add(f.get(idCol));
        }
        return ids;
    }


    /** Item id -> price of one, from the official market, 100 ids per request. */
    static Map<String, Long> fetch(List<String> ids, String region) throws IOException, InterruptedException {
        String base = MARKETS.get(region);
        if (base == null) throw new IllegalArgumentException("Unknown market region: " + region);

        Map<String, Long> prices = new HashMap<>();
        for (int i = 0; i < ids.size(); i += PER_REQUEST) {
            String chunk = String.join(",", ids.subList(i, Math.min(i + PER_REQUEST, ids.size())));
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/GetWorldMarketSearchList"))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "BlackDesert")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"searchResult\":\"" + chunk + "\"}"))
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IOException("The " + region + " market answered HTTP " + response.statusCode());
            }
            // "4470-28357-45100-57479648|4680-23496-10100-103749319" = id-stock-price-totalTrades per item
            for (String entry : resultMsg(response.body()).split("\\|")) {
                String[] parts = entry.split("-");
                if (parts.length == 4) prices.put(parts[0], Long.parseLong(parts[2]));
            }
        }
        return prices;
    }


    /** Takes resultMsg out of {"resultCode":0,"resultMsg":"..."} (Java has no JSON reader built in). */
    static String resultMsg(String body) throws IOException {
        if (!body.contains("\"resultCode\":0")) throw new IOException("The market refused the request: " + body);
        int start = body.indexOf("\"resultMsg\":\"");
        if (start < 0) return "";
        start += "\"resultMsg\":\"".length();
        return body.substring(start, body.indexOf('"', start));
    }
}