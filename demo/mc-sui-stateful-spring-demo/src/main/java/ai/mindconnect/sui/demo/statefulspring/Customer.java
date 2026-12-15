package ai.mindconnect.sui.demo.statefulspring;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * A customer: a mutable bean whose rules are Bean Validation annotations. The
 * edit dialog keeps one in its state and the form writes into it, so Jackson
 * must be able to read and write it by its getters and setters.
 */
public class Customer {

    private String id;
    @NotBlank
    @Size(max = 40)
    private String name;
    @NotBlank
    @Email
    private String email;

    public Customer() {
    }

    public Customer(String id, String name, String email) {
        this.id = id;
        this.name = name;
        this.email = email;
    }

    public Customer copy() {
        return new Customer(id, name, email);
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
}
