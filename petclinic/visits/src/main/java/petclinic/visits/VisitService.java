package petclinic.visits;

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import petclinic.model.NotFoundException;

@Service
@Transactional
public class VisitService {
    private final VisitRepository repository;

    public VisitService(VisitRepository repository) { this.repository = repository; }

    @Transactional(readOnly = true)
    public Page<Visit> page(int number, int size) {
        return repository.findAll(PageRequest.of(number, size, Sort.by("id")));
    }

    @Transactional(readOnly = true)
    public Visit get(int id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Visit", id));
    }

    @Transactional(readOnly = true)
    public List<Visit> all() { return repository.findAll(); }

    public Visit save(Visit it) { return repository.save(it); }

    public void delete(int id) { repository.delete(get(id)); }
}
