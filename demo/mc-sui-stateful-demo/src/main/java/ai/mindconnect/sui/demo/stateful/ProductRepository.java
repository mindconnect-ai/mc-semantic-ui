package ai.mindconnect.sui.demo.stateful;

import ai.mindconnect.ui.stateful.TableSort;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory products, seeded at start. A real app would put a repository here. */
public class ProductRepository {

    public static final List<String> CATEGORIES = List.of("Shoes", "Shirts", "Hats", "Bags");

    private final Map<UUID, Product> products = new ConcurrentHashMap<>();
    private volatile Runnable changed = () -> { };

    public ProductRepository() {
        String[] names = {"Runner", "Trail", "Court", "Classic", "Oxford", "Polo", "Tee", "Beanie",
                "Cap", "Fedora", "Tote", "Backpack", "Duffel", "Loafer", "Boot", "Sandal", "Hoodie",
                "Cardigan", "Visor", "Satchel", "Sneaker", "Slipper", "Blazer", "Vest", "Bucket"};
        for (int i = 0; i < names.length; i++) {
            String category = CATEGORIES.get(i % CATEGORIES.size());
            save(new Product(UUID.randomUUID(), String.format("SKU-%03d", i + 1), names[i],
                    category, BigDecimal.valueOf(1990L + i * 350L, 2), i % 7 != 3));
        }
    }

    /** Products matching {@code query} in the order {@code sort} asks for — by SKU when it is {@code null} —, from {@code offset}. */
    public List<Product> find(String query, TableSort sort, int offset, int limit) {
        Comparator<Product> order = Comparator.comparing(Product::sku);
        if (sort != null) {
            Comparator<Product> by = switch (sort.column()) {
                case "name" -> Comparator.comparing(Product::name, String.CASE_INSENSITIVE_ORDER);
                case "category" -> Comparator.comparing(Product::category);
                case "price" -> Comparator.comparing(Product::price);
                case "active" -> Comparator.comparing(Product::active);
                default -> Comparator.comparing(Product::sku);
            };
            order = (sort.descending() ? by.reversed() : by).thenComparing(Product::sku);
        }
        return matching(query).stream().sorted(order).skip(offset).limit(limit).toList();
    }

    public long count(String query) {
        return matching(query).size();
    }

    public Optional<Product> byId(UUID id) {
        return Optional.ofNullable(products.get(id));
    }

    /** Runs {@code listener} after every save and delete. */
    public void onChange(Runnable listener) {
        this.changed = listener;
    }

    public Product save(Product product) {
        products.put(product.id(), product);
        changed.run();
        return product;
    }

    public boolean delete(UUID id) {
        boolean deleted = products.remove(id) != null;
        if (deleted) changed.run();
        return deleted;
    }

    private List<Product> matching(String query) {
        String q = query == null ? "" : query.trim().toLowerCase();
        List<Product> out = new ArrayList<>();
        for (Product p : products.values()) {
            if (q.isEmpty() || p.name().toLowerCase().contains(q) || p.sku().toLowerCase().contains(q)
                    || p.category().toLowerCase().contains(q)) {
                out.add(p);
            }
        }
        return out;
    }
}
