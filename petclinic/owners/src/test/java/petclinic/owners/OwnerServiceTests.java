package petclinic.owners;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import petclinic.model.NotFoundException;

class OwnerServiceTests {
    private final OwnerRepository repository = mock(OwnerRepository.class);
    private final OwnerService service = new OwnerService(repository);

    @Test
    void getsAndDeletes() {
        Owner it = new Owner();
        when(repository.findById(1)).thenReturn(Optional.of(it));
        assertThat(service.get(1)).isSameAs(it);
        service.delete(1);
        verify(repository).delete(it);
    }

    @Test
    void failsForAnUnknownId() {
        when(repository.findById(2)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(2)).isInstanceOf(NotFoundException.class).hasMessageContaining("2");
    }
}
