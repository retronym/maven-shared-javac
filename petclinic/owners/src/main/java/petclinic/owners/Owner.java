package petclinic.owners;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import petclinic.model.Person;

@Entity
@Table(name = "owners")
public class Owner extends Person {
    @NotBlank
    private String address;

    @Digits(fraction = 0, integer = 10)
    private String telephone;

    @OneToMany(cascade = CascadeType.ALL, fetch = FetchType.EAGER)
    @JoinColumn(name = "owner_id")
    @OrderBy("name")
    private List<Pet> pets = new ArrayList<>();

    public String getAddress() { return address; }

    public void setAddress(String address) { this.address = address; }

    public String getTelephone() { return telephone; }

    public void setTelephone(String telephone) { this.telephone = telephone; }

    public List<Pet> getPets() { return pets; }

    public Optional<Pet> pet(String name) {
        return pets.stream().filter(pet -> pet.getName().equalsIgnoreCase(name)).findFirst();
    }
}
