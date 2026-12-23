package modular;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class ModularTest {
    @Test
    void loads() {
        Assertions.assertEquals("Modular", Modular.class.getSimpleName());
    }
}
