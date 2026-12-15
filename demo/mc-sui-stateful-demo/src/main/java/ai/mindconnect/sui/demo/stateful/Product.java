package ai.mindconnect.sui.demo.stateful;

import java.math.BigDecimal;
import java.util.UUID;

/** A product; the demo's whole domain model. {@code id} is {@code null} until it is first saved. */
public record Product(UUID id, String sku, String name, String category, BigDecimal price, boolean active) {

    public Product withId(UUID id) {
        return new Product(id, sku, name, category, price, active);
    }
}
