package petclinic.app;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import petclinic.owners.OwnerService;
import petclinic.vets.VetService;
import petclinic.visits.VisitService;

@RestController
public class WelcomeController {
    private final OwnerService owners;
    private final VetService vets;
    private final VisitService visits;

    public WelcomeController(OwnerService owners, VetService vets, VisitService visits) {
        this.owners = owners;
        this.vets = vets;
        this.visits = visits;
    }

    @GetMapping("/")
    public Map<String, Integer> counts() {
        return Map.of("owners", owners.all().size(), "vets", vets.all().size(), "visits", visits.all().size());
    }
}
