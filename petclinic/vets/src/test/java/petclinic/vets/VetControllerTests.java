package petclinic.vets;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import petclinic.model.NotFoundException;

class VetControllerTests {
    private final VetService service = mock(VetService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new VetController(service)).build();

    @Test
    void answersNotFound() throws Exception {
        when(service.get(7)).thenThrow(new NotFoundException("Vet", 7));
        mvc.perform(get("/vets/7")).andExpect(status().isNotFound());
    }
}
