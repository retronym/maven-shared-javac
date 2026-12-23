package petclinic.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "petclinic")
public class PetClinicApplication {
    public static void main(String[] args) { SpringApplication.run(PetClinicApplication.class, args); }
}
