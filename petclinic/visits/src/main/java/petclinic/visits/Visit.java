package petclinic.visits;

import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import java.time.LocalDate;
import petclinic.model.BaseEntity;
import petclinic.owners.Pet;

@Entity
@Table(name = "visits")
public class Visit extends BaseEntity {
    private LocalDate date = LocalDate.now();

    @NotBlank
    private String description;

    @ManyToOne
    @JoinColumn(name = "pet_id")
    private Pet pet;

    public LocalDate getDate() { return date; }

    public void setDate(LocalDate date) { this.date = date; }

    public String getDescription() { return description; }

    public void setDescription(String description) { this.description = description; }

    public Pet getPet() { return pet; }

    public void setPet(Pet pet) { this.pet = pet; }
}
