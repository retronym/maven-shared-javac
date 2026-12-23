package petclinic.visits;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import petclinic.model.NotFoundException;

class VisitControllerTests {
    private final VisitService service = mock(VisitService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new VisitController(service)).build();

    @Test
    void answersNotFound() throws Exception {
        when(service.get(7)).thenThrow(new NotFoundException("Visit", 7));
        mvc.perform(get("/visits/7")).andExpect(status().isNotFound());
    }
}
