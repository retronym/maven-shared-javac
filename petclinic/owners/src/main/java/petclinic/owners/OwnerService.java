package petclinic.owners;

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import petclinic.model.NotFoundException;

@Service
@Transactional
public class OwnerService {
    private final OwnerRepository repository;

    public OwnerService(OwnerRepository repository) { this.repository = repository; }

    @Transactional(readOnly = true)
    public Page<Owner> page(int number, int size) {
        return repository.findAll(PageRequest.of(number, size, Sort.by("id")));
    }

    @Transactional(readOnly = true)
    public Owner get(int id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Owner", id));
    }

    @Transactional(readOnly = true)
    public List<Owner> all() { return repository.findAll(); }

    public Owner save(Owner it) { return repository.save(it); }

    public void delete(int id) { repository.delete(get(id)); }
}
