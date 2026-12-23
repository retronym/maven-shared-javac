package petclinic.vets;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VetRepository extends JpaRepository<Vet, Integer> {
    List<Vet> findByLastNameOrderByFirstName(String lastName);
}
