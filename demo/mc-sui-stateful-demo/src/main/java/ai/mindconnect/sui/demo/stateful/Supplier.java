package ai.mindconnect.sui.demo.stateful;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A supplier: a mutable bean with setters, its rules as Bean Validation
 * annotations — the other kind of model next to the {@link Product} record.
 * Jackson keeps it in the page's model by its getters and setters.
 */
public class Supplier {

    @NotBlank
    @Size(max = 40)
    private String name;
    @NotBlank
    @Email
    private String email;
    @NotNull
    @Min(1)
    @Max(60)
    private Integer leadDays;
    private boolean preferred;

    public Supplier() {
    }

    public Supplier(String name, String email, Integer leadDays) {
        this.name = name;
        this.email = email;
        this.leadDays = leadDays;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public Integer getLeadDays() { return leadDays; }
    public void setLeadDays(Integer leadDays) { this.leadDays = leadDays; }
    public boolean isPreferred() { return preferred; }
    public void setPreferred(boolean preferred) { this.preferred = preferred; }
}
