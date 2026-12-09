import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * StorageValue - how much silver the items in your storage are worth on the
 * Central Market.
 * Reads the scanner's totals (item,total,rounded,unsure) and the market prices
 * (bdo_market.py: itemId,name,price,...) and writes
 * id,name,quantity,price_each,total_value.
 * java mathCalc\StorageValue.java <scan>-totals.csv market_NA.csv [output.csv]
 */
public class StorageValue {

    record Price(String id, long each) {
    }

    record Line(String id, String name, long quantity, Long priceEach, long totalValue) {
    }

    public static void main(String[] args) throws Exception {

        Path totals = Path.of(args[0]);
        Path output = args.length > 2 ? Path.of(args[2]) : defaultOutput(totals);

        Map<String, Price> prices = MarketPrices.forScan(totals, Path.of("icons_and_data/icons/manifest.csv"), "NA");
        List<Line> lines = valueStorage(totals, prices);

        writeCsv(lines, output);
        long total = lines.stream().mapToLong(Line::totalValue).sum();
        System.out.printf("Wrote %s: %d items, worth %,d silver%n", output, lines.size(), total);
    }

    /**
     * Market file -> lookup table: item name (lowercase) -> id and price of one.
     */
    static Map<String, Price> loadPrices(Path marketCsv) throws IOException {
        List<String> rows = Files.readAllLines(marketCsv, StandardCharsets.UTF_8);
        List<String> header = csvFields(rows.get(0).replace("\uFEFF", ""));
        int idCol = header.indexOf("itemId"), nameCol = header.indexOf("name"), priceCol = header.indexOf("price");
        if (idCol < 0 || nameCol < 0 || priceCol < 0) {
            throw new IOException(marketCsv + " has no itemId / name / price columns");
        }
        Map<String, Price> prices = new HashMap<>();
        for (String row : rows.subList(1, rows.size())) {
            List<String> f = csvFields(row);
            if (f.size() <= Math.max(idCol, Math.max(nameCol, priceCol)))
                continue;
            String price = f.get(priceCol);
            if (price.isEmpty())
                continue;
            prices.putIfAbsent(f.get(nameCol).toLowerCase(), new Price(f.get(idCol), Long.parseLong(price)));
        }
        return prices;
    }

    /** The scan's totals, each with its market value; most valuable first. */
    static List<Line> valueStorage(Path totalsCsv, Map<String, Price> prices) throws IOException {
        List<Line> lines = new ArrayList<>();
        List<String> rows = Files.readAllLines(totalsCsv, StandardCharsets.UTF_8);
        for (String row : rows.subList(1, rows.size())) { // item,total,rounded,unsure
            List<String> f = csvFields(row);
            String name = f.get(0);
            if (name.isBlank() || name.startsWith("NOT RECOGNISED"))
                continue;
            long quantity = Long.parseLong(f.get(1));
            Price p = prices.get(name.toLowerCase());
            if (p == null)
                lines.add(new Line("", name, quantity, null, 0));
            else
                lines.add(new Line(p.id(), name, quantity, p.each(), quantity * p.each()));
        }
        lines.sort(Comparator.comparingLong(Line::totalValue).reversed());
        return lines;
    }

    /** Writes the value CSV: total_value,id,name, with a TOTAL line at the end. */
    static void writeCsv(List<Line> lines, Path output) throws IOException {
        List<String> out = new ArrayList<>();
        out.add("total_value,id,name");
        long grandTotal = 0;
        for (Line l : lines) {
            out.add(String.join(",",
                    l.priceEach() == null ? "" : String.valueOf(l.totalValue()), // empty = not on the market
                    l.id(),
                    quote(l.name())));
            grandTotal += l.totalValue();
        }
        out.add(grandTotal + ",,\"TOTAL\"");
        Files.write(output, out, StandardCharsets.UTF_8);
    }

    /**
     * Where a scan's value CSV goes: a "values" folder next to the scanner's
     * "results" folder,
     * Screenshots\Uploads\results\TestAlch-totals.csv ->
     * Screenshots\Uploads\values\TestAlch-storage-value.csv
     * The folder is made the first time it's needed.
     */
    static Path defaultOutput(Path totalsCsv) throws IOException {
        Path folder = totalsCsv.toAbsolutePath().getParent().resolveSibling("values");
        Files.createDirectories(folder);
        String name = totalsCsv.getFileName().toString().replace("-totals.csv", "") + "-storage-value.csv";
        return folder.resolve(name);
    }

    static String quote(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    static List<String> csvFields(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else if (c == '"')
                    quoted = false;
                else
                    cell.append(c);
            } else if (c == '"')
                quoted = true;
            else if (c == ',') {
                fields.add(cell.toString());
                cell.setLength(0);
            } else
                cell.append(c);
        }
        fields.add(cell.toString());
        return fields;
    }
}