import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Prices what can be crafted from a storage and plans what to craft. craftable.py and Test_BDO.sql find the crafts. */
public class CraftedValue {

    record Item(String id, String name, double quantity) {}

    /** A storage item that can fill an ingredient, and how many one craft needs. */
    record Option(String id, String name, long perCraft) {}

    /** One recipe. made and bonus are for a single craft, need is the ingredient to get (or null). */
    record Recipe(Item made, List<Item> bonus, List<List<Option>> ingredients, long crafts, Item need) {}

    /** One craft in a list, values are after tax. noPrice = items without any price, they count as 0. */
    record Craft(Item made, long crafts, List<Item> bonus, List<Item> used, Item need,
                 Long value, long ingredientsValue, Long profit, List<String> noPrice) {}

    record Leftover(String id, String name, long quantity, Long value) {}

    record Result(List<Craft> plan, List<Leftover> leftovers, List<Craft> all, List<Craft> missing) {}

    /** What you keep of a sale: 65% after market tax, plus the Value Pack's 30% bonus on that. */
    static final double AFTER_TAX = 0.65 * 1.30;

    static final Path SCRIPT = Path.of("mathCalc/craftable.py").toAbsolutePath();

    /** What vendors charge for ingredients the market doesn't sell (id,name,price). */
    static final Path VENDOR_FILE = Path.of("values/vendor-prices.csv").toAbsolutePath();

    static Result forScan(Path totalsCsv, List<StorageValue.Line> storage, String region, Path savedPrices)
            throws IOException, InterruptedException {
        List<Recipe> recipes = readRecipes(runSql(totalsCsv));
        Set<String> ids = new LinkedHashSet<>();
        for (Recipe r : recipes) {
            ids.add(r.made().id());
            r.bonus().forEach(b -> ids.add(b.id()));
            r.ingredients().forEach(i -> i.forEach(o -> ids.add(o.id())));
            if (r.need() != null) ids.add(r.need().id());
        }
        Map<String, Long> prices = ids.isEmpty() ? Map.of() : prices(ids, region, savedPrices);

        Map<String, Long> vendor = vendorPrices();

        // what is in the storage right now
        Map<String, Long> stock = new HashMap<>();
        for (StorageValue.Line l : storage) stock.merge(l.name().toLowerCase(), l.quantity(), Long::sum);

        Map<String, Craft> all = new LinkedHashMap<>(), missing = new LinkedHashMap<>();
        for (Recipe r : recipes) {
            Craft c = craft(r, r.crafts(), new HashMap<>(stock), prices, vendor);
            // some items have several recipes, keep the one with the most profit
            (r.need() == null ? all : missing).merge(c.made().id(), c, (a, b) -> BEST_FIRST.compare(b, a) < 0 ? b : a);
        }

        List<Craft> plan = plan(recipes, stock, prices, vendor);
        List<Leftover> leftovers = new ArrayList<>();
        for (StorageValue.Line l : storage) {
            long left = stock.getOrDefault(l.name().toLowerCase(), 0L);
            if (left <= 0) continue;
            Long value = l.priceEach() == null ? null : Math.round(left * l.priceEach() * AFTER_TAX);
            leftovers.add(new Leftover(l.id(), l.name(), left, value));
            stock.remove(l.name().toLowerCase());
        }
        leftovers.sort(Comparator.comparingLong((Leftover l) -> l.value() == null ? -1 : l.value()).reversed());
        return new Result(plan, leftovers, sorted(all), sorted(missing));
    }

    /** Takes the most profitable craft, uses up its ingredients, and repeats until nothing makes a profit. */
    static List<Craft> plan(List<Recipe> recipes, Map<String, Long> stock, Map<String, Long> prices,
                            Map<String, Long> vendor) {
        List<Craft> plan = new ArrayList<>();
        while (true) {
            Recipe best = null;
            long bestProfit = 0;
            for (Recipe r : recipes) {
                long crafts = r.need() == null ? possible(r, stock) : 0;
                if (crafts < 1) continue;
                long profit = profitOf(craft(r, crafts, new HashMap<>(stock), prices, vendor));
                if (profit > bestProfit) {
                    best = r;
                    bestProfit = profit;
                }
            }
            if (best == null) return plan;
            plan.add(craft(best, possible(best, stock), stock, prices, vendor));
        }
    }

    /** How many times a recipe can be crafted, the ingredient you have the least of decides. */
    static long possible(Recipe r, Map<String, Long> stock) {
        long crafts = Long.MAX_VALUE;
        for (List<Option> options : r.ingredients()) {
            long enough = 0;
            for (Option o : options) enough += stock.getOrDefault(o.name().toLowerCase(), 0L) / o.perCraft();
            crafts = Math.min(crafts, enough);
        }
        return crafts;
    }

    /** Crafts a recipe, taking its ingredients out of the stock. */
    static Craft craft(Recipe r, long crafts, Map<String, Long> stock, Map<String, Long> prices,
                       Map<String, Long> vendor) {
        List<Item> used = new ArrayList<>(), bonus = new ArrayList<>();
        for (List<Option> options : r.ingredients()) {
            long left = crafts;
            for (Option o : options) {
                long have = stock.getOrDefault(o.name().toLowerCase(), 0L);
                long now = Math.min(left, have / o.perCraft());
                if (now < 1) continue;
                stock.put(o.name().toLowerCase(), have - now * o.perCraft());
                used.add(new Item(o.id(), o.name(), now * o.perCraft()));
                left -= now;
            }
        }
        for (Item b : r.bonus()) bonus.add(new Item(b.id(), b.name(), b.quantity() * crafts));
        Item made = new Item(r.made().id(), r.made().name(), r.made().quantity() * crafts);

        List<String> noPrice = new ArrayList<>();
        long ingredients = 0, extra = 0;
        for (Item i : used) ingredients += cost(i, prices, vendor, AFTER_TAX, noPrice);
        for (Item i : bonus) extra += worth(i, prices, AFTER_TAX, noPrice);
        // the missing ingredient has to be bought, so it costs the full price
        if (r.need() != null) ingredients += cost(r.need(), prices, vendor, 1, noPrice);
        Long value = null, profit = null;
        if (prices.containsKey(made.id())) {
            value = worth(made, prices, AFTER_TAX, noPrice) + extra;
            profit = value - ingredients;
        }
        return new Craft(made, crafts, bonus, used, r.need(), value, ingredients, profit, noPrice);
    }

    /** An ingredient's market value, or what a vendor charges for it when the market doesn't sell it. */
    static long cost(Item i, Map<String, Long> prices, Map<String, Long> vendor, double keep, List<String> noPrice) {
        if (!prices.containsKey(i.id()) && vendor.containsKey(i.id())) return Math.round(i.quantity() * vendor.get(i.id()));
        return worth(i, prices, keep, noPrice);
    }

    static long worth(Item i, Map<String, Long> prices, double keep, List<String> noPrice) {
        Long each = prices.get(i.id());
        if (each == null) {
            noPrice.add(i.name());
            return 0;
        }
        return Math.round(i.quantity() * each * keep);
    }

    static long profitOf(Craft c) {
        return c.profit() == null ? Long.MIN_VALUE : c.profit();
    }

    /** True when the missing ingredient has no price, so its cost isn't in the profit. */
    static boolean costUnknown(Craft c) {
        return c.need() != null && c.noPrice().contains(c.need().name());
    }

    /** Most profit first, crafts with an unknown cost after the others. */
    static final Comparator<Craft> BEST_FIRST = Comparator.comparing(CraftedValue::costUnknown)
            .thenComparing(Comparator.comparingLong(CraftedValue::profitOf).reversed());

    static List<Craft> sorted(Map<String, Craft> crafts) {
        List<Craft> list = new ArrayList<>(crafts.values());
        list.sort(BEST_FIRST);
        return list;
    }

    /** Turns the SQL's rows (type,recipe_id,item_id,item_name,quantity,crafts,ingredient_id) into recipes. */
    static List<Recipe> readRecipes(List<String> rows) {
        Map<String, Item> made = new LinkedHashMap<>(), need = new HashMap<>();
        Map<String, Long> crafts = new HashMap<>();
        Map<String, List<Item>> bonus = new HashMap<>();
        Map<String, Map<String, List<Option>>> options = new HashMap<>();
        for (String row : rows) {
            List<String> f = StorageValue.csvFields(row);
            if (f.size() < 7 || f.get(0).equals("type")) continue;
            String recipe = f.get(1), id = f.get(2), name = f.get(3);
            double quantity = Double.parseDouble(f.get(4));
            switch (f.get(0)) {
                case "made", "missing" -> {
                    made.put(recipe, new Item(id, name, quantity));
                    crafts.put(recipe, Long.parseLong(f.get(5)));
                }
                case "need" -> need.put(recipe, new Item(id, name, quantity));
                case "bonus" -> bonus.computeIfAbsent(recipe, k -> new ArrayList<>()).add(new Item(id, name, quantity));
                case "option" -> options.computeIfAbsent(recipe, k -> new LinkedHashMap<>())
                        .computeIfAbsent(f.get(6), k -> new ArrayList<>()).add(new Option(id, name, (long) quantity));
            }
        }
        List<Recipe> recipes = new ArrayList<>();
        made.forEach((recipe, item) -> {
            long n = crafts.get(recipe);
            List<Item> extras = new ArrayList<>();
            for (Item b : bonus.getOrDefault(recipe, List.of())) extras.add(new Item(b.id(), b.name(), b.quantity() / n));
            recipes.add(new Recipe(new Item(item.id(), item.name(), item.quantity() / n), extras,
                    new ArrayList<>(options.get(recipe).values()), n, need.get(recipe)));
        });
        return recipes;
    }

    /** Live prices, or the saved file when the market doesn't answer. */
    static Map<String, Long> prices(Set<String> ids, String region, Path savedPrices)
            throws IOException, InterruptedException {
        try {
            return MarketPrices.fetch(new ArrayList<>(ids), region);
        } catch (IOException e) {
            Map<String, Long> prices = new HashMap<>();
            StorageValue.loadPrices(savedPrices).values().forEach(p -> prices.put(p.id(), p.each()));
            return prices;
        }
    }

    /** Item id -> vendor price. Empty when the file is missing, crafting then works without it. */
    static Map<String, Long> vendorPrices() throws IOException {
        Map<String, Long> prices = new HashMap<>();
        if (!Files.exists(VENDOR_FILE)) return prices;
        List<String> rows = Files.readAllLines(VENDOR_FILE, StandardCharsets.UTF_8);
        for (String row : rows.subList(1, rows.size())) {
            List<String> f = StorageValue.csvFields(row);
            if (f.size() < 3) continue;
            String price = f.get(2).replaceAll("\\D", "");   // "50,000" is fine too
            if (!price.isEmpty()) prices.put(f.get(0).trim(), Long.parseLong(price));
        }
        return prices;
    }

    static List<String> runSql(Path totalsCsv) throws IOException, InterruptedException {
        Path out = Files.createTempFile("craftable", ".csv");
        try {
            Process p = new ProcessBuilder("python", SCRIPT.toString(), totalsCsv.toString())
                    .redirectOutput(out.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("craftable.py took too long");
            }
            if (p.exitValue() != 0) throw new IOException("craftable.py failed");
            return Files.readAllLines(out, StandardCharsets.UTF_8);
        } finally {
            Files.deleteIfExists(out);
        }
    }

    /** The storage after crafting: the planned crafts, then the leftover items. Values are after tax. */
    static void writeCsv(Result result, Path output) throws IOException {
        List<String> out = new ArrayList<>();
        out.add("total_value,id,name,quantity,kind");
        for (Craft c : result.plan()) {
            out.add(String.join(",", c.value().toString(), c.made().id(), StorageValue.quote(c.made().name()),
                    String.valueOf(Math.round(c.made().quantity())), "crafted"));
        }
        for (Leftover l : result.leftovers()) {
            out.add(String.join(",", l.value() == null ? "" : l.value().toString(), l.id(),
                    StorageValue.quote(l.name()), String.valueOf(l.quantity()), "leftover"));
        }
        Files.write(output, out, StandardCharsets.UTF_8);
    }
}
