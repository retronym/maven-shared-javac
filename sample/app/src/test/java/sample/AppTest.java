package sample;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class AppTest {
    @Test
    void loads() {
        Assertions.assertEquals("App", App.class.getSimpleName());
    }
}
