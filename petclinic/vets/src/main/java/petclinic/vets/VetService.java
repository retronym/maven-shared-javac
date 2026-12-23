package petclinic.vets;

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import petclinic.model.NotFoundException;

@Service
@Transactional
public class VetService {
    private final VetRepository repository;

    public VetService(VetRepository repository) { this.repository = repository; }

    @Transactional(readOnly = true)
    public Page<Vet> page(int number, int size) {
        return repository.findAll(PageRequest.of(number, size, Sort.by("id")));
    }

    @Transactional(readOnly = true)
    public Vet get(int id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Vet", id));
    }

    @Transactional(readOnly = true)
    public List<Vet> all() { return repository.findAll(); }

    public Vet save(Vet it) { return repository.save(it); }

    public void delete(int id) { repository.delete(get(id)); }
}
