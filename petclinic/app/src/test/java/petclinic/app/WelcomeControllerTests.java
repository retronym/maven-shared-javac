package petclinic.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import org.junit.jupiter.api.Test;
import petclinic.owners.OwnerService;
import petclinic.vets.VetService;
import petclinic.visits.VisitService;

class WelcomeControllerTests {
    @Test
    void countsWhatThereIs() {
        var controller = new WelcomeController(mock(OwnerService.class), mock(VetService.class), mock(VisitService.class));
        assertThat(controller.counts()).containsEntry("owners", 0).hasSize(3);
    }
}
