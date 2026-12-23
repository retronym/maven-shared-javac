package sample;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class ApiTest {
    @Test
    void loads() {
        Assertions.assertEquals("Api", Api.class.getSimpleName());
    }
}
