package sample;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class ImplTest {
    @Test
    void loads() {
        Assertions.assertEquals("Impl", Impl.class.getSimpleName());
    }
}
