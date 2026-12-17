package ai.mindconnect.sui.demo.statefulspring;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The customers, in memory and seeded at start: an ordinary Spring bean the
 * page gets through its constructor. Every save is announced as a
 * {@link CustomerChangedEvent}, so open pages can update without the service
 * depending on the view endpoint.
 */
@Service
public class CustomerService {

    private final Map<String, Customer> customers = new ConcurrentHashMap<>();
    private final ApplicationEventPublisher events;

    public CustomerService(ApplicationEventPublisher events) {
        this.events = events;
        for (Customer seed : List.of(
                new Customer("c1", "Ada Lovelace", "ada@example.com"),
                new Customer("c2", "Grace Hopper", "grace@example.com"),
                new Customer("c3", "Alan Turing", "alan@example.com"))) {
            customers.put(seed.getId(), seed);
        }
    }

    public List<Customer> findAll() {
        return customers.values().stream().map(Customer::copy).sorted(Comparator.comparing(Customer::getId)).toList();
    }

    public Optional<Customer> findById(String id) {
        return Optional.ofNullable(customers.get(id)).map(Customer::copy);
    }

    public void save(Customer customer) {
        customers.put(customer.getId(), customer.copy());
        events.publishEvent(new CustomerChangedEvent(customer.getId()));
    }
}
