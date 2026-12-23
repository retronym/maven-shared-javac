package petclinic.model;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;

class BaseEntityTests {
    @Test
    void isNewUntilItHasAnId() {
        BaseEntity entity = new BaseEntity() {};
        assertThat(entity.isNew()).isTrue();
        entity.setId(1);
        assertThat(entity.isNew()).isFalse();
    }
}
